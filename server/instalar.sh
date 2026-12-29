#!/usr/bin/env bash
# Instalador del servidor de Carlos Travels para una máquina Debian con Docker.
# No instala Docker ni cambia el cortafuegos. Se puede ejecutar las veces que haga falta.
set -euo pipefail

SIMULACRO=0
SOLO_COMPROBAR=0
for arg in "$@"; do
  case "$arg" in
    --simulacro) SIMULACRO=1 ;;
    --comprobar) SOLO_COMPROBAR=1 ;;
    -h | --ayuda)
      echo "Uso: ./instalar.sh [--simulacro | --comprobar]"
      echo "  --simulacro  pregunta y enseña lo que haría, sin tocar nada"
      echo "  --comprobar  solo revisa el archivo .env"
      exit 0
      ;;
    *)
      echo "Opción desconocida: $arg (usa --ayuda)" >&2
      exit 2
      ;;
  esac
done

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
[[ -f compose.yaml ]] || { echo "Ejecuta el instalador desde la carpeta server/ del proyecto." >&2; exit 1; }

error() { echo "ERROR: $*" >&2; }
fallo() { error "$@"; exit 1; }

# --- Comprobaciones de cada valor -------------------------------------------

dominio_valido() {
  local d=$1 etiqueta='[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?'
  if [[ $d == example.com || $d == *.example.com ]]; then
    error "«$d» es el dominio de ejemplo: escribe el tuyo."
  elif [[ ${#d} -le 253 && $d =~ ^($etiqueta\.)+$etiqueta$ && ! $d =~ ^[0-9.]+$ ]]; then
    return 0
  else
    error "Dominio no válido: «$d». Solo el nombre (p. ej. viajes.midominio.es), en minúsculas, sin https://, sin puerto y sin usar una IP."
  fi
  return 1
}

puerto_valido() {
  [[ $1 =~ ^[1-9][0-9]{0,4}$ ]] && (($1 <= 65535)) && return 0
  error "Puerto no válido: «$1». Usa un número entre 1 y 65535."
  return 1
}

gigas_validos() {
  [[ $1 =~ ^[1-9][0-9]{0,5}$ ]] && return 0
  error "Cuota no válida: «$1». Usa un número entero de gigas, por ejemplo 50."
  return 1
}

carpeta_valida() {
  # Sin caracteres que cambien de sentido dentro de .env o de compose.
  local permitido='^(/|\./)[A-Za-z0-9._/-]+$'
  if [[ $1 =~ $permitido && ! $1 =~ (^|/)\.\.(/|$) && $1 != / && $1 != ./ ]]; then
    return 0
  fi
  error "Carpeta no válida: «$1». Empieza por / o por ./ y usa solo letras sin acentos, números, punto, guion y barra."
  return 1
}

direccion_valida() {
  local o='(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])'
  [[ $1 =~ ^($o\.){3}$o$ ]] && return 0
  error "Dirección no válida: «$1». Usa una IPv4, por ejemplo 127.0.0.1 o la IP de esta máquina en tu red."
  return 1
}

# Lee un valor de .env sin ejecutar el archivo.
leer_env() {
  [[ -f .env ]] || return 0
  sed -n "s/^$1=//p" .env | tail -n 1 | tr -d '\r'
}

comprobar_env() {
  local ok=0 dominio https http bind datos cuota proxy perfil acme
  dominio=$(leer_env CARLOS_DOMAIN)
  https=$(leer_env CARLOS_HTTPS_PORT)
  http=$(leer_env CARLOS_HTTP_PORT)
  bind=$(leer_env CARLOS_BIND_ADDR)
  datos=$(leer_env CARLOS_DATA_DIR)
  cuota=$(leer_env CARLOS_QUOTA_GB)
  proxy=$(leer_env CARLOS_TRUST_PROXY)
  perfil=$(leer_env COMPOSE_PROFILES)
  acme=$(leer_env CARLOS_ACME_HTTP_PORT)
  dominio_valido "$dominio" || ok=1
  puerto_valido "${https:-443}" || ok=1
  puerto_valido "${http:-8080}" || ok=1
  direccion_valida "${bind:-127.0.0.1}" || ok=1
  carpeta_valida "${datos:-./datos}" || ok=1
  gigas_validos "${cuota:-50}" || ok=1
  [[ ${proxy:-false} == true || ${proxy:-false} == false ]] || { error "CARLOS_TRUST_PROXY debe ser true o false."; ok=1; }
  [[ -z $perfil || $perfil == caddy ]] || { error "COMPOSE_PROFILES debe estar vacío o ser caddy."; ok=1; }
  if [[ $perfil == caddy ]]; then
    puerto_valido "${acme:-80}" || ok=1
    if [[ ${https:-443} == 80 ]]; then
      error "Con Caddy, el puerto HTTPS no puede ser el 80."
      ok=1
    fi
    if [[ ${https:-443} == "${acme:-80}" ]]; then
      error "El puerto HTTPS y el del certificado (CARLOS_ACME_HTTP_PORT) no pueden ser el mismo."
      ok=1
    fi
    if [[ ${https:-443} == "${http:-8080}" || ${acme:-80} == "${http:-8080}" ]]; then
      error "El puerto local del servicio no puede coincidir con los de Caddy."
      ok=1
    fi
  fi
  return $ok
}

if ((SOLO_COMPROBAR)); then
  [[ -f .env ]] || fallo "No existe el archivo .env."
  comprobar_env || exit 1
  echo "El archivo .env es correcto."
  exit 0
fi

# --- Preguntas ---------------------------------------------------------------

# preguntar VARIABLE "texto" "valor propuesto" [comprobación]
# shellcheck disable=SC2034 # escribe en la variable del llamante por referencia
preguntar() {
  local -n destino=$1
  local texto=$2 propuesto=$3 valida=${4:-} respuesta
  while true; do
    read -r -p "$texto [$propuesto]: " respuesta || fallo "Se acabó la entrada antes de terminar."
    respuesta=${respuesta:-$propuesto}
    if [[ -z $valida ]] || "$valida" "$respuesta"; then
      destino=$respuesta
      return
    fi
  done
}

# Devuelve éxito solo si se contesta que sí.
confirmar() {
  local respuesta
  read -r -p "$1 [s/N]: " respuesta || return 1
  [[ $respuesta == [sSyY]* ]]
}

ejecutar() {
  if ((SIMULACRO)); then
    echo "  (simulacro) $*"
  else
    "$@"
  fi
}

if ! ((SIMULACRO)); then
  command -v docker >/dev/null 2>&1 || fallo "Docker no está instalado. Instálalo siguiendo docs/servidor.md y vuelve a ejecutar esto."
  docker compose version >/dev/null 2>&1 || fallo "Falta el complemento «docker compose». Mira docs/servidor.md."
  docker info >/dev/null 2>&1 || fallo "No puedo hablar con Docker. Ejecuta el instalador con sudo o añade tu usuario al grupo docker."
fi

escribir=1
if [[ -f .env ]]; then
  echo "Ya hay un archivo .env:"
  sed 's/^/    /' .env
  if confirmar "¿Quieres sustituirlo? (si no, se usa tal cual)"; then
    escribir=1
  else
    escribir=0
    comprobar_env || fallo "Corrige el archivo .env o sustitúyelo."
  fi
fi

if ((escribir)); then
  dominio_previo=$(leer_env CARLOS_DOMAIN)
  echo
  echo "¿Cómo van a llegar los móviles al servidor?"
  echo "  1) Caddy pide un certificado para tu dominio (hay que abrir puertos en el router)"
  echo "  2) Ya tengo un proxy inverso con HTTPS"
  echo "  3) VPN privada (Tailscale)"
  modo=""
  while [[ $modo != [123] ]]; do
    preguntar modo "Elige 1, 2 o 3" "1"
  done

  preguntar dominio "Dominio (sin https:// ni puerto)" "${dominio_previo:-viajes.midominio.es}" dominio_valido
  preguntar https "Puerto HTTPS que usarán los móviles" "$(v=$(leer_env CARLOS_HTTPS_PORT); echo "${v:-443}")" puerto_valido
  perfil="" acme=80 bind=127.0.0.1 proxy=true
  propuesto_http=$(leer_env CARLOS_HTTP_PORT)
  preguntar http "Puerto local del servicio" "${propuesto_http:-8080}" puerto_valido
  case $modo in
    1)
      perfil=caddy
      echo "El certificado se comprueba desde Internet por el puerto 80 (o por el 443)."
      preguntar acme "Puerto de esta máquina para el reto HTTP (el router debe enviar ahí el 80)" "80" puerto_valido
      ;;
    2)
      echo "Si el proxy está en esta misma máquina, deja 127.0.0.1."
      preguntar bind "Dirección en la que escuchará el servicio" "127.0.0.1" direccion_valida
      ;;
  esac
  preguntar datos "Carpeta de datos" "$(v=$(leer_env CARLOS_DATA_DIR); echo "${v:-./datos}")" carpeta_valida
  preguntar cuota "Espacio máximo por familia, en GB" "$(v=$(leer_env CARLOS_QUOTA_GB); echo "${v:-50}")" gigas_validos

  contenido="CARLOS_DOMAIN=$dominio
CARLOS_HTTPS_PORT=$https
CARLOS_HTTP_PORT=$http
CARLOS_BIND_ADDR=$bind
CARLOS_DATA_DIR=$datos
CARLOS_QUOTA_GB=$cuota
CARLOS_TRUST_PROXY=$proxy
COMPOSE_PROFILES=$perfil
CARLOS_ACME_HTTP_PORT=$acme
CARLOS_MODO=$modo"

  if [[ $perfil == caddy && ($https == 80 || $https == "$acme" || $https == "$http" || $acme == "$http") ]]; then
    fallo "Con Caddy, los puertos HTTPS, del certificado y local tienen que ser distintos, y el HTTPS no puede ser el 80."
  fi

  if ((SIMULACRO)); then
    echo
    echo "(simulacro) Escribiría este .env, legible solo por ti:"
    printf '%s\n' "$contenido" | sed 's/^/    /'
  else
    umask_anterior=$(umask)
    umask 077
    if [[ -f .env ]]; then
      cp -- .env .env.anterior
      chmod 600 .env.anterior
    fi
    printf '%s\n' "$contenido" >.env.nuevo
    mv -- .env.nuevo .env
    umask "$umask_anterior"
    echo "Archivo .env guardado."
  fi
else
  dominio=$(leer_env CARLOS_DOMAIN)
  https=$(v=$(leer_env CARLOS_HTTPS_PORT); echo "${v:-443}")
  http=$(v=$(leer_env CARLOS_HTTP_PORT); echo "${v:-8080}")
  bind=$(v=$(leer_env CARLOS_BIND_ADDR); echo "${v:-127.0.0.1}")
  datos=$(v=$(leer_env CARLOS_DATA_DIR); echo "${v:-./datos}")
  perfil=$(leer_env COMPOSE_PROFILES)
  acme=$(v=$(leer_env CARLOS_ACME_HTTP_PORT); echo "${v:-80}")
  modo=$(leer_env CARLOS_MODO)
  if [[ $perfil == caddy ]]; then
    modo=1
  elif [[ $modo != 3 ]]; then
    modo=2
  fi
fi

url="https://$dominio"
[[ $https == 443 ]] || url="$url:$https"

# --- Carpeta de datos --------------------------------------------------------

sudo_si_hace_falta=()
((EUID == 0)) || sudo_si_hace_falta=(sudo)

if [[ ! -d $datos || $(stat -c %u -- "$datos") != 65532 ]]; then
  echo
  echo "La carpeta de datos «$datos» tiene que existir y pertenecer al usuario 65532 (el del contenedor)."
  if ((SIMULACRO)) || confirmar "¿La preparo ahora (puede pedir la contraseña de sudo)?"; then
    ejecutar "${sudo_si_hace_falta[@]}" install -d -m 700 -o 65532 -g 65532 -- "$datos"
  else
    echo "Hazlo tú y vuelve a ejecutar el instalador:"
    echo "  sudo install -d -m 700 -o 65532 -g 65532 $datos"
    exit 1
  fi
fi

# --- Arranque ----------------------------------------------------------------

echo
echo "Construyendo y arrancando el servicio (la primera vez tarda unos minutos)..."
ejecutar docker compose up -d --build

if ! ((SIMULACRO)); then
  sano=0
  for _ in $(seq 1 30); do
    if docker compose exec -T carlos /carlos-server healthcheck >/dev/null 2>&1; then
      sano=1
      break
    fi
    sleep 2
  done
  if ((!sano)); then
    docker compose logs --tail 30 carlos >&2 || true
    fallo "El servicio no responde. Arriba tienes sus últimos mensajes."
  fi
  echo "El servicio funciona."
else
  echo "  (simulacro) esperaría a que el servicio respondiera"
fi

echo
case $modo in
  1)
    echo "En el router, redirige hacia esta máquina (yo no toco ni el router ni el cortafuegos):"
    echo "  - TCP $https de Internet -> puerto $https"
    echo "  - TCP 80 de Internet -> puerto $acme (para el certificado)"
    if ! ((SIMULACRO)) && command -v curl >/dev/null 2>&1; then
      if curl -sS --max-time 20 -o /dev/null "$url/v1/info" 2>/dev/null; then
        echo "Comprobado: $url responde con un certificado válido."
      else
        echo "AVISO: desde aquí $url todavía no responde. Puede tardar un poco, o faltar el DNS o los puertos."
        echo "       Mira «docker compose logs caddy» y prueba desde un móvil con datos."
      fi
    fi
    ;;
  2)
    echo "Configura tu proxy para que $url envíe las peticiones a http://$bind:$http"
    echo "(si el proxy está en otra máquina, usa la IP de esta y limita el puerto a él en tu cortafuegos)."
    ;;
  3)
    echo "Con Tailscale instalado y HTTPS activado en tu red privada, ejecuta:"
    echo "  sudo tailscale serve --bg --https=$https http://127.0.0.1:$http"
    echo "El dominio tiene que ser el nombre .ts.net de esta máquina."
    ;;
esac

# --- Emparejamiento ----------------------------------------------------------

echo
if ((SIMULACRO)); then
  echo "  (simulacro) docker compose exec -T carlos /carlos-server bootstrap"
  exit 0
fi

familias=$(docker compose exec -T carlos /carlos-server families)
if [[ -z $familias ]] || confirmar "Ya hay familias dadas de alta. ¿Genero un código para una familia NUEVA?"; then
  docker compose exec -T carlos /carlos-server bootstrap
  echo "En la app: Mi familia -> Conexión -> Servidor propio. Dirección: $url"
else
  echo "Para añadir un móvil, invítalo desde la app de otro, o mira «Emparejar móviles» en docs/servidor.md."
fi
