package app

import (
	"errors"
	"fmt"
	"net"
	"regexp"
	"strconv"
	"strings"
	"time"
)

// Config holds everything that can be tuned through CARLOS_* environment variables.
type Config struct {
	DataDir string
	Addr    string
	// PublicURL is derived from CARLOS_DOMAIN and CARLOS_HTTPS_PORT; invitations carry it.
	PublicURL string
	// TrustProxy makes the pairing rate limit use the address added by a reverse proxy.
	TrustProxy bool

	QuotaBytes     int64
	MaxBatchBytes  int64
	MaxObjectBytes int64
	MaxChunkBytes  int64
	MinFreeBytes   int64

	InviteTTL     time.Duration
	PairPerMinute int
	// IdleTimeout cuts a transfer that stops moving; big files have no total limit.
	IdleTimeout time.Duration
}

// DefaultConfig returns the values used when nothing is set.
func DefaultConfig() Config {
	return Config{
		DataDir:        "data",
		Addr:           "127.0.0.1:8080",
		QuotaBytes:     50 << 30,
		MaxBatchBytes:  8 << 20,
		MaxObjectBytes: 2 << 30,
		MaxChunkBytes:  64 << 20,
		MinFreeBytes:   1 << 30,
		InviteTTL:      10 * time.Minute,
		PairPerMinute:  10,
		IdleTimeout:    60 * time.Second,
	}
}

var hostLabel = regexp.MustCompile(`^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$`)

func checkDomain(domain string) error {
	if domain == "example.com" || strings.HasSuffix(domain, ".example.com") {
		return errors.New("CARLOS_DOMAIN sigue con el valor de ejemplo: pon tu dominio real")
	}
	labels := strings.Split(domain, ".")
	bad := len(domain) > 253 || len(labels) < 2 || net.ParseIP(domain) != nil
	for _, l := range labels {
		bad = bad || !hostLabel.MatchString(l)
	}
	if bad {
		return fmt.Errorf("CARLOS_DOMAIN=%q no es un dominio válido: escribe solo el nombre, por ejemplo viajes.midominio.es, "+
			"sin https://, sin puerto, sin barras, en minúsculas y sin usar una dirección IP", domain)
	}
	return nil
}

func parsePort(name, value string) (int, error) {
	n, err := strconv.Atoi(value)
	if err != nil || n < 1 || n > 65535 {
		return 0, fmt.Errorf("%s=%q no es un puerto válido: usa un número entre 1 y 65535", name, value)
	}
	return n, nil
}

// publicURL builds the address the phones use. Port 443 is left out.
func publicURL(domain string, port int) string {
	if port == 443 {
		return "https://" + domain
	}
	return "https://" + domain + ":" + strconv.Itoa(port)
}

// ConfigFromEnv reads and validates the CARLOS_* variables. Errors are shown
// to the person running the server, so they are in Spanish.
func ConfigFromEnv(env func(string) string) (Config, error) {
	c := DefaultConfig()
	if v := env("CARLOS_DATA_DIR"); v != "" {
		c.DataDir = v
	}

	httpsPort := 443
	if v := env("CARLOS_HTTPS_PORT"); v != "" {
		n, err := parsePort("CARLOS_HTTPS_PORT", v)
		if err != nil {
			return c, err
		}
		httpsPort = n
	}
	if v := env("CARLOS_HTTP_PORT"); v != "" {
		n, err := parsePort("CARLOS_HTTP_PORT", v)
		if err != nil {
			return c, err
		}
		c.Addr = "127.0.0.1:" + strconv.Itoa(n)
	}
	if v := env("CARLOS_ADDR"); v != "" {
		if _, _, err := net.SplitHostPort(v); err != nil {
			return c, fmt.Errorf("CARLOS_ADDR=%q no es válido: usa el formato dirección:puerto", v)
		}
		c.Addr = v
	}
	if v := env("CARLOS_DOMAIN"); v != "" {
		if err := checkDomain(v); err != nil {
			return c, err
		}
		c.PublicURL = publicURL(v, httpsPort)
	}
	switch v := env("CARLOS_TRUST_PROXY"); v {
	case "", "false":
	case "true":
		c.TrustProxy = true
	default:
		return c, fmt.Errorf("CARLOS_TRUST_PROXY=%q no es válido: usa true o false", v)
	}

	// Sizes are whole GiB.
	sizes := []struct {
		name   string
		lowest int64
		target *int64
	}{
		{"CARLOS_QUOTA_GB", 1, &c.QuotaBytes},
		{"CARLOS_MIN_FREE_GB", 0, &c.MinFreeBytes},
	}
	for _, s := range sizes {
		if v := env(s.name); v != "" {
			n, err := strconv.ParseInt(v, 10, 64)
			if err != nil || n < s.lowest || n > 1<<20 {
				return c, fmt.Errorf("%s=%q no es válido: usa un número entero de gigas, como mínimo %d", s.name, v, s.lowest)
			}
			*s.target = n << 30
		}
	}
	return c, nil
}
