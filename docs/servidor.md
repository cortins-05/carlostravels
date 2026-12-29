# Servidor propio

Un buzón pequeño, en tu casa, que puede sustituir a Google Drive. Guarda y entrega los lotes de cambios y las fotos de la familia. No mezcla viajes, no lee su contenido para decidir nada y no usa IA. Los móviles siguen funcionando sin conexión.

> La app de **Android** ya sabe usarlo, desde **Grupos → el grupo → Conexión → Servidor propio**. La de iPhone, todavía no (ver `docs/conexion.md`).

Un servidor puede guardar varios [grupos](grupos.md) separados (en el servidor y en sus órdenes se llaman «familias»), con un código inicial para cada uno (`bootstrap`). Cada uno solo ve lo suyo. Las fotos y los datos se guardan **sin cifrar** en el disco del servidor: quien administra la máquina puede verlos.

## 1. Qué máquina crear en Proxmox

**Recomendado: una máquina virtual (VM) pequeña con Debian, con Docker dentro.** No un contenedor LXC.

- La documentación de Proxmox dice que, cuando se busca el máximo aislamiento, ejecutar contenedores dentro de una VM sigue siendo la práctica recomendada ([documentación de LXC](https://pve.proxmox.com/pve-docs/chapter-pct.html)).
- Una VM tiene su propio núcleo. Un LXC comparte el de Proxmox, y para usar Docker dentro hay que relajar su aislamiento (`nesting`, `keyctl`).
- Este servicio puede estar expuesto a Internet y vive junto a otros servicios de la familia.

| Recurso | Sugerencia |
|---|---|
| CPU | 2 núcleos |
| RAM | 2 GB |
| Disco del sistema | 16 GB |
| Disco de datos | según tus fotos: cuenta con 100 GB o más si guardáis originales |

Son puntos de partida, no medidas. Los originales de un viaje pueden ocupar varios gigas, y cada familia tiene un máximo (`CARLOS_QUOTA_GB`, 50 por defecto). Las copias de seguridad ocupan otro tanto y deben ir a **otro** disco.

Los pasos para crear la VM están en la [documentación oficial de máquinas virtuales](https://pve.proxmox.com/pve-docs/chapter-qm.html). Aquí no se indican menús de Proxmox porque no se han comprobado en una instalación real.

## 2. Instalar

En la VM, con Debian ya instalado:

1. Instala Docker Engine y el complemento Compose siguiendo la [guía oficial para Debian](https://docs.docker.com/engine/install/debian/).
2. Descarga el proyecto y entra en la carpeta del servidor:

   ```bash
   sudo apt-get install -y git
   git clone https://github.com/cortins-05/carlostravels.git
   cd carlostravels/server
   ```

3. Decide cómo llegarán los móviles (apartado 3) y ejecuta el instalador:

   ```bash
   sudo ./instalar.sh
   ```

El instalador pregunta el dominio, el puerto y el modo, escribe `.env` (solo legible por su dueño), prepara la carpeta de datos, arranca el servicio, comprueba que responde y muestra el **código de emparejamiento**. Se puede repetir: no cambia un `.env` que ya exista sin preguntar (y guarda el anterior en `.env.anterior`). No instala Docker ni toca el cortafuegos.

- `./instalar.sh --simulacro` enseña lo que haría sin cambiar nada.
- `sudo ./instalar.sh --comprobar` revisa el `.env`.

### A mano, sin instalador

```bash
cp .env.example .env
nano .env
./instalar.sh --comprobar
sudo install -d -m 700 -o 65532 -g 65532 datos
sudo docker compose up -d --build
sudo docker compose exec carlos /carlos-server bootstrap
```

### Ajustes de `.env`

| Variable | Qué es | Por defecto |
|---|---|---|
| `CARLOS_DOMAIN` | Tu dominio, sin `https://` ni puerto. No vale una IP | obligatorio |
| `CARLOS_HTTPS_PORT` | Puerto HTTPS de los móviles, el que quieras | 443 |
| `CARLOS_HTTP_PORT` | Puerto HTTP local del servicio | 8080 |
| `CARLOS_BIND_ADDR` | Dirección en la que escucha ese puerto | 127.0.0.1 |
| `CARLOS_DATA_DIR` | Carpeta de datos (usuario 65532) | ./datos |
| `CARLOS_QUOTA_GB` | Espacio máximo por familia | 50 |
| `CARLOS_TRUST_PROXY` | `true` si delante hay un proxy tuyo | false |
| `COMPOSE_PROFILES` | `caddy` para usar Caddy | vacío |
| `CARLOS_ACME_HTTP_PORT` | Puerto de la máquina para el reto del certificado | 80 |

La dirección pública sale de dominio y puerto, por ejemplo `https://viajes.midominio.es:8443`, y es la que va en las invitaciones. Si algo está mal, el servicio no arranca y dice qué. Tras cambiar `.env`: `sudo docker compose up -d`.

Sin ajustar `.env`, el servicio solo escucha en la propia máquina.

## 3. Entrar desde fuera de casa

Las apps exigen **HTTPS con un certificado válido**.

| Opción | A favor | En contra |
|---|---|---|
| Dominio propio y Caddy | Los móviles no instalan nada | Hay que abrir puertos; el servicio queda visible en Internet |
| VPN privada (Tailscale) | No se abre ningún puerto; solo entran tus dispositivos; sirve detrás de CG-NAT | Todos los móviles necesitan Tailscale encendido; dependes de un tercero |
| Cloudflare Tunnel | No se abre ningún puerto | Cloudflare descifra el tráfico; límite de tamaño por petición |

### A) Dominio propio y Caddy

1. Apunta el dominio (registro A o AAAA) a la IP pública de tu casa. Si la IP cambia, necesitas DNS dinámico.
2. En el router, redirige hacia la VM el puerto HTTPS que hayas elegido y el 80.
3. En el instalador elige el modo 1.

Caddy pide y renueva el certificado solo. **Sobre los puertos:** el servicio puede usar cualquier puerto HTTPS (8443, por ejemplo), pero para conceder el certificado la autoridad se conecta desde Internet al **puerto 80** (reto HTTP) o al **443** (reto TLS-ALPN). Al menos uno tiene que llegar a Caddy ([documentación de Caddy](https://caddyserver.com/docs/automatic-https)). El 80 de tu router puede redirigirse a otro puerto de la VM (`CARLOS_ACME_HTTP_PORT`).

**Si ni el 80 ni el 443 pueden llegar** (tu operador los bloquea o ya los usa otro servicio), hay dos salidas:

- **Usar el proxy que ya ocupa esos puertos** (modo 2, abajo).
- **Reto DNS:** Caddy demuestra que el dominio es tuyo creando un registro TXT, sin abrir puertos para el certificado. La imagen oficial no trae los módulos de los proveedores de DNS: hay que construir una propia con `xcaddy`, como explica la [documentación de la imagen de Caddy](https://hub.docker.com/_/caddy), añadir el módulo de tu proveedor, poner la directiva `tls { dns ... }` en el `Caddyfile` y darle al contenedor la clave de la API del DNS (fuera del repositorio). Este camino **no está preparado ni probado** en este proyecto. Con reto DNS el puerto HTTPS puede ser cualquiera, pero ese puerto sí hay que abrirlo para que entren los móviles.

Si tu operador usa CG-NAT no podrás abrir puertos: usa la VPN.

### B) Ya tengo un proxy inverso

Modo 2. El proxy pone el certificado y envía las peticiones a `http://IP:CARLOS_HTTP_PORT`.

- Si el proxy está en otra máquina, pon en `CARLOS_BIND_ADDR` la IP de la VM en tu red y limita con el cortafuegos quién puede entrar a ese puerto: entre el proxy y la VM los datos van sin cifrar.
- Debe admitir peticiones de al menos 70 MB y añadir `X-Forwarded-For`.
- `CARLOS_HTTPS_PORT` es el puerto público del proxy.

### C) VPN privada con Tailscale

1. Instala Tailscale en la VM y en cada móvil, con vuestra red privada.
2. Activa HTTPS en la consola de Tailscale ([guía oficial](https://tailscale.com/docs/how-to/set-up-https-certificates)). Ojo: el nombre de la máquina queda publicado en un registro público de certificados; no pongas en él nombres ni datos personales.
3. En el instalador elige el modo 3 y usa como dominio el nombre completo `.ts.net` de la VM.
4. Ejecuta la orden que muestra el instalador, del estilo de:

   ```bash
   sudo tailscale serve --bg --https=443 http://127.0.0.1:8080
   ```

   Referencia: [`tailscale serve`](https://tailscale.com/docs/reference/tailscale-cli/serve). Usa `serve` (privado), no `funnel` (público).

Este modo no se ha probado con una red Tailscale real.

### Cloudflare Tunnel

Posible, con el modo 2, pero ten en cuenta que Cloudflare [limita cada petición a 100 MB](https://developers.cloudflare.com/support/troubleshooting/http-status-codes/4xx-client-error/error-413/) en los planes Free y Pro, y que ve el contenido sin cifrar. El servicio admite subir los archivos grandes a trozos, así que el límite no estorba mientras cada trozo sea menor. No se ha probado.

## 4. Emparejar móviles

No hay contraseñas. Cada móvil recibe su propia llave a cambio de un código de un solo uso.

- **Primer móvil:** `sudo docker compose exec carlos /carlos-server bootstrap` da un código válido 1 hora. En la app: Grupos → el grupo → Conexión → Servidor propio, con la dirección y el código.
- **Los demás:** un móvil ya conectado crea una invitación (QR o enlace) válida 10 minutos.
- **Si no queda ningún móvil conectado:**

  ```bash
  sudo docker compose exec carlos /carlos-server families
  sudo docker compose exec carlos /carlos-server invite --family ID_DE_LA_FAMILIA
  ```

No compartas códigos ni enlaces fuera de la familia: quien tenga uno sin usar puede entrar.

## 5. Móvil perdido o robado

Desde otro móvil (pantalla de conexión) o en el servidor:

```bash
sudo docker compose exec carlos /carlos-server families
sudo docker compose exec carlos /carlos-server devices --family ID_DE_LA_FAMILIA
sudo docker compose exec carlos /carlos-server revoke --family ID_DE_LA_FAMILIA --device ID_DEL_MOVIL
```

El móvil deja de poder entrar al momento y se anulan sus invitaciones pendientes. **No borra** lo que ya tenía guardado dentro. Revisa después la lista por si hay móviles que no reconozcas: cualquier móvil conectado puede invitar y quitar a otros.

## 6. Copias de seguridad

> **Una instantánea (snapshot) de Proxmox guardada en el mismo disco no es una copia de seguridad.** Si el disco falla, se pierden las dos. La copia tiene que acabar en otro disco o en otra máquina.

La copia se hace **con el servicio en marcha**: una instantánea coherente de la base de datos y todos los archivos, comprobados con su resumen SHA-256. Desde la carpeta `server/`:

```bash
sudo install -d -m 700 -o 65532 -g 65532 copias
NOMBRE=$(date +%F-%H%M)
sudo docker compose run --rm --no-deps -v "$PWD/copias:/copias" carlos backup /copias/$NOMBRE
sudo docker compose run --rm --no-deps -v "$PWD/copias:/copias" carlos verify-backup /copias/$NOMBRE
```

Después **llévala fuera** de la VM (con `rsync`, a un disco externo, a otro servidor...) junto con tu `.env`, y vuelve a comprobarla allí de vez en cuando. Cada copia es completa: borra las antiguas cuando sobren. Contiene las fotos sin cifrar; guárdala donde solo entre la familia.

Las copias de Proxmox (`vzdump`) a otro almacenamiento son un buen complemento ([documentación](https://pve.proxmox.com/pve-docs/chapter-vzdump.html)). Si restauras la VM desde una copia o instantánea de Proxmox, ejecuta una vez:

```bash
sudo docker compose exec carlos /carlos-server reset-cursors
```

### Restaurar

```bash
sudo docker compose stop carlos
sudo mv datos datos.antiguo
sudo install -d -m 700 -o 65532 -g 65532 datos
sudo docker compose run --rm --no-deps -v "$PWD/copias:/copias" carlos restore /copias/NOMBRE_DE_LA_COPIA
sudo docker compose up -d
```

`restore` comprueba la copia entera antes de escribir y se niega a sobrescribir datos. Si cambiaste `CARLOS_DATA_DIR`, usa esa carpeta. Cuando veas que todo está bien, borra `datos.antiguo`.

Los móviles detectan que el servidor ha vuelto atrás y vuelven a subir todo lo que tienen, originales incluidos.

Las invitaciones y los accesos quedan como estaban al hacer la copia: **si habías quitado un móvil después, quítalo otra vez**.

## 7. Actualizar

Haz antes una copia. Después:

```bash
git pull
sudo docker compose up -d --build
sudo docker compose ps
```

Las imágenes base están fijadas por su resumen (digest) en `Dockerfile` y `compose.yaml`: no cambian solas. Para recibir parches de seguridad hay que actualizar esos valores (llegan con el proyecto, o míralos con `docker buildx imagetools inspect IMAGEN:ETIQUETA`). Actualiza también Debian con `apt`.

Para volver a una versión anterior, usa la copia: una base de datos nueva puede no abrirse con un programa antiguo.

## 8. Problemas frecuentes

| Qué pasa | Qué mirar |
|---|---|
| No arranca | `sudo docker compose logs carlos`: el mensaje dice qué ajuste está mal |
| "no puedo crear" o "permisos" | La carpeta de datos debe ser del usuario 65532 |
| El certificado no sale | `sudo docker compose logs caddy`; DNS y puertos del router |
| Desde casa no abre pero fuera sí | El router no permite volver a entrar por la IP pública (NAT loopback) |
| La app dice que no hay espacio | Cuota de la familia, o disco casi lleno (se reserva 1 GB libre) |
| La app dice que el código no vale | Caducado o ya usado: crea otro |

Los registros del servicio no contienen llaves, nombres, identificadores, direcciones ni contenidos. Los de Caddy sí pueden incluir direcciones IP y rutas cuando anotan un error.

La descripción de la API está en `server/openapi.yaml`.
