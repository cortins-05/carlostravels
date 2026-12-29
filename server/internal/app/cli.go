package app

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"time"
)

const usage = `carlos-server <orden>

  serve                              arranca el servicio
  bootstrap                          código de un solo uso para el primer móvil de una familia
  families                           lista las familias y su espacio usado
  invite --family ID                 invitación de un solo uso para una familia que ya existe
  devices --family ID                lista los móviles emparejados
  revoke --family ID --device ID     quita el acceso a un móvil
  backup CARPETA                     copia coherente en una carpeta vacía
  verify-backup CARPETA              comprueba una copia
  restore CARPETA                    rellena una carpeta de datos vacía desde una copia
  reset-cursors                      tras restaurar una instantánea de la máquina: los móviles lo descargan todo
  check-config                       comprueba la configuración
  healthcheck                        lo usa el contenedor
`

// Run executes one command and returns the exit status.
func Run(ctx context.Context, args []string, env func(string) string, stdout, stderr io.Writer) int {
	if err := run(ctx, args, env, stdout, stderr); err != nil {
		fmt.Fprintln(stderr, "error:", err)
		return 1
	}
	return 0
}

func run(ctx context.Context, args []string, env func(string) string, stdout, stderr io.Writer) error {
	if len(args) == 0 {
		fmt.Fprint(stderr, usage)
		return errors.New("falta la orden")
	}
	cfg, err := ConfigFromEnv(env)
	if err != nil {
		return err
	}
	command, rest := args[0], args[1:]
	flags := flag.NewFlagSet(command, flag.ContinueOnError)
	flags.SetOutput(stderr)
	family := flags.String("family", "", "identificador de la familia")
	device := flags.String("device", "", "identificador del móvil")
	if err := flags.Parse(rest); err != nil {
		return err
	}
	dirArg := func() (string, error) {
		if flags.NArg() != 1 {
			return "", errors.New("falta la carpeta")
		}
		return flags.Arg(0), nil
	}

	switch command {
	case "healthcheck":
		return healthcheck(ctx, cfg.Addr)
	case "check-config":
		fmt.Fprintf(stdout, "configuración correcta\ndirección pública: %s\ncuota por familia: %d GiB\n",
			cfg.PublicURL, cfg.QuotaBytes>>30)
		return nil
	case "verify-backup", "restore":
		dir, err := dirArg()
		if err != nil {
			return err
		}
		if command == "restore" {
			n, err := Restore(ctx, dir, cfg.DataDir)
			if err == nil {
				fmt.Fprintf(stdout, "restaurado: base de datos y %d archivos\n", n)
			}
			return err
		}
		n, err := VerifyBackup(ctx, dir)
		if err == nil {
			fmt.Fprintf(stdout, "la copia es correcta: base de datos y %d archivos\n", n)
		}
		return err
	case "serve", "bootstrap", "families", "invite", "devices", "revoke", "backup", "reset-cursors":
	default:
		fmt.Fprint(stderr, usage)
		return fmt.Errorf("orden desconocida %q", command)
	}

	store, err := OpenStore(ctx, cfg.DataDir)
	if err != nil {
		return err
	}
	defer store.Close()

	needFamily := func() error {
		if !isUUID(*family) {
			return errors.New("--family necesita el identificador de una familia (orden families)")
		}
		return nil
	}

	switch command {
	case "serve":
		return serve(ctx, store, cfg, stderr)
	case "bootstrap":
		code, _, err := store.CreateInvite(ctx, "", "", bootstrapTTL)
		if err != nil {
			return err
		}
		fmt.Fprintf(stdout, "Código de emparejamiento (un solo uso, caduca en 1 hora):\n\n  %s\n\n", groupCode(code))
		if cfg.PublicURL != "" {
			fmt.Fprintf(stdout, "Dirección del servidor: %s\n", cfg.PublicURL)
		}
	case "families":
		rows, err := store.db.QueryContext(ctx, "SELECT id, name, used_bytes FROM families ORDER BY created_at")
		if err != nil {
			return err
		}
		defer rows.Close()
		for rows.Next() {
			var id, name string
			var used int64
			if err := rows.Scan(&id, &name, &used); err != nil {
				return err
			}
			fmt.Fprintf(stdout, "%s  %q  %d bytes\n", id, name, used)
		}
		return rows.Err()
	case "invite":
		if err := needFamily(); err != nil {
			return err
		}
		code, _, err := store.CreateInvite(ctx, *family, "", cfg.InviteTTL)
		if errors.Is(err, errNotFound) {
			return errors.New("esa familia no existe")
		}
		if err != nil {
			return err
		}
		fmt.Fprintf(stdout, "Invitación (un solo uso, caduca en %d minutos):\n\n  %s\n\n", int(cfg.InviteTTL.Minutes()), groupCode(code))
		if cfg.PublicURL != "" {
			var name string
			if err := store.db.QueryRowContext(ctx, "SELECT name FROM families WHERE id = ?", *family).Scan(&name); err != nil {
				return err
			}
			link, _ := inviteLinks(*family, name, cfg.PublicURL, code)
			fmt.Fprintln(stdout, link)
		}
	case "devices":
		if err := needFamily(); err != nil {
			return err
		}
		list, err := store.Devices(ctx, *family)
		if err != nil {
			return err
		}
		for _, d := range list {
			state := "activo"
			if d.RevokedAt != nil {
				state = "sin acceso"
			}
			fmt.Fprintf(stdout, "%s  %q  %s  visto por última vez %s\n", d.ID, d.Name, state,
				time.UnixMilli(d.LastSeenAt).UTC().Format(time.RFC3339))
		}
	case "revoke":
		if err := needFamily(); err != nil {
			return err
		}
		if !isUUID(*device) {
			return errors.New("--device necesita el identificador de un móvil (orden devices)")
		}
		err := store.Revoke(ctx, *family, *device)
		if errors.Is(err, errNotFound) {
			return errors.New("ese móvil no está en esa familia")
		}
		if err != nil {
			return err
		}
		fmt.Fprintln(stdout, "acceso retirado")
	case "backup":
		dir, err := dirArg()
		if err != nil {
			return err
		}
		if _, err := store.Backup(ctx, dir); err != nil {
			return err
		}
		n, err := VerifyBackup(ctx, dir)
		if err != nil {
			return err
		}
		fmt.Fprintf(stdout, "copia hecha y comprobada: base de datos y %d archivos\n", n)
	case "reset-cursors":
		if err := store.ResetCursors(ctx); err != nil {
			return err
		}
		fmt.Fprintln(stdout, "hecho")
	}
	return nil
}

func serve(ctx context.Context, store *Store, cfg Config, stderr io.Writer) error {
	log := slog.New(slog.NewTextHandler(stderr, nil))
	if err := store.CleanUploads(ctx); err != nil {
		return err
	}
	srv := &http.Server{
		Handler:           NewServer(store, cfg, log).Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       2 * time.Minute,
		MaxHeaderBytes:    16 << 10,
		// The default logger prints client addresses.
		ErrorLog: slog.NewLogLogger(slog.DiscardHandler, slog.LevelError),
	}
	listener, err := net.Listen("tcp", cfg.Addr)
	if err != nil {
		return fmt.Errorf("no puedo escuchar en %s: ¿está ocupado el puerto? (%w)", cfg.Addr, err)
	}
	log.Info("listening", "addr", listener.Addr().String())

	failed := make(chan error, 1)
	go func() { failed <- srv.Serve(listener) }()
	ticker := time.NewTicker(6 * time.Hour)
	defer ticker.Stop()
	for {
		select {
		case err := <-failed:
			return err
		case <-ticker.C:
			if err := store.CleanUploads(ctx); err != nil {
				log.Error("cleaning uploads", "error", err)
			}
		case <-ctx.Done():
			shutdown, cancel := context.WithTimeout(context.Background(), 20*time.Second)
			defer cancel()
			return srv.Shutdown(shutdown)
		}
	}
}

func healthcheck(ctx context.Context, addr string) error {
	_, port, err := net.SplitHostPort(addr)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, "http://127.0.0.1:"+port+"/healthz", nil)
	if err != nil {
		return err
	}
	// Never through a proxy from the environment.
	client := &http.Client{Transport: &http.Transport{}}
	res, err := client.Do(req)
	if err != nil {
		return err
	}
	res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("estado %d", res.StatusCode)
	}
	return nil
}
