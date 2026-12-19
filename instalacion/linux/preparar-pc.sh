#!/usr/bin/env bash
# Prepara la PC del gimnasio para SUMMIT en Linux: carpetas, permisos, scripts y archivos de configuración.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: preparar-pc.sh [opciones]

Crea la estructura de SUMMIT (por defecto en /opt/summit):
  app/                  el backend (summit-backend.jar) y app/config/application.properties (privado)
  web/                  la app compilada que muestra Caddy
  caddy/                Caddy, su Caddyfile y sus certificados
  scripts/              estos scripts (copias, restauración, chequeo...)
  config/               summit.conf (opciones) y secretos-copias.dat (claves cifradas)
  datos/uploads/        certificados médicos y fotos de los socios
  copias/               copias de seguridad
  logs/                 registros
  restauraciones/       carpeta de trabajo para restaurar copias
  versiones/            la versión anterior, para volver atrás después de una actualización

Opciones:
  --raiz RUTA           Carpeta de instalación (por defecto /opt/summit)
  --rehacer-permisos    Vuelve a poner los permisos iniciales de las carpetas
  -h, --help            Muestra esta ayuda
EOF
}

RAIZ='/opt/summit'
REHACER_PERMISOS=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --raiz)             RAIZ="${2:-}"; shift 2 ;;
        --rehacer-permisos) REHACER_PERMISOS=1; shift ;;
        -h|--help)          uso; exit 0 ;;
        *)                  summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

RAIZ="$(readlink -m "$RAIZ")"
RAIZ="${RAIZ%/}"
[[ -z "$RAIZ" ]] && RAIZ='/'

if ! test_summit_admin; then
    summit_aviso 'Aviso: no se está ejecutando como root. Funciona igual, pero tu usuario queda como dueño de las carpetas privadas.'
    summit_aviso '       En la PC del gimnasio conviene correrlo con sudo.'
fi

# Primera vez = todavía no existe config/summit.conf. Después, los permisos no se pisan porque instalar-servicios.sh
# les asigna acceso a los usuarios de los servicios (summit-backend y summit-web).
PRIMERA_VEZ=0
[[ ! -f "$RAIZ/config/summit.conf" ]] && PRIMERA_VEZ=1

CARPETAS=(
    app app/config app/tmp web caddy caddy/datos scripts config
    datos datos/uploads copias logs restauraciones versiones
)
for c in "${CARPETAS[@]}"; do
    mkdir -p "$RAIZ/$c"
done

if [[ "$PRIMERA_VEZ" -eq 1 || "$REHACER_PERMISOS" -eq 1 ]]; then
    chmod 755 "$RAIZ"
    for privada in app/config caddy/datos config datos copias logs restauraciones versiones; do
        chmod 700 "$RAIZ/$privada"
    done
    summit_ok "Carpetas listas en $RAIZ (las privadas, solo para root/propietario)."
    if [[ "$REHACER_PERMISOS" -eq 1 && "$PRIMERA_VEZ" -eq 0 ]]; then
        summit_aviso 'Permisos rehechos: corré instalar-servicios.sh para devolverles el acceso a los servicios.'
    fi
else
    summit_ok "Carpetas de $RAIZ al día (los permisos no se tocaron)."
fi

# Scripts (si este script no está corriendo ya desde la carpeta instalada)
DESTINO_SCRIPTS="$RAIZ/scripts"
if [[ "$SCRIPT_DIR" != "$DESTINO_SCRIPTS" ]]; then
    find "$SCRIPT_DIR" -maxdepth 1 -type f \( -name '*.sh' -o -name '*.sql' \) -exec cp -f {} "$DESTINO_SCRIPTS/" \;
    mkdir -p "$DESTINO_SCRIPTS/plantillas"
    cp -f "$SCRIPT_DIR/plantillas/"* "$DESTINO_SCRIPTS/plantillas/"
    chmod +x "$DESTINO_SCRIPTS/"*.sh
    summit_ok "Scripts copiados a $DESTINO_SCRIPTS."
fi

# Opciones de los scripts
RUTA_CONFIG="$RAIZ/config/summit.conf"
if [[ ! -f "$RUTA_CONFIG" ]]; then
    summit_require_cmd python3 "Instalalo con: sudo apt install python3"
    # Detectar nombre habitual del servicio MySQL si systemd está disponible
    MYSQL_SVC='mysql'
    if command -v systemctl >/dev/null 2>&1; then
        for cand in mysql mysqld mariadb; do
            if systemctl list-unit-files "${cand}.service" >/dev/null 2>&1 && systemctl list-unit-files "${cand}.service" | grep -q "^${cand}\.service"; then
                MYSQL_SVC="$cand"
                break
            fi
        done
    fi
    python3 -c '
import sys
src, dst, raiz, mysql_svc = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
with open(src, "r", encoding="utf-8") as f:
    txt = f.read()
txt = txt.replace("/opt/summit", raiz)
if mysql_svc != "mysql":
    txt = txt.replace("MYSQL_SERVICIO=\x27mysql\x27", f"MYSQL_SERVICIO=\x27{mysql_svc}\x27")
with open(dst, "w", encoding="utf-8", newline="\n") as f:
    f.write(txt)
' "$SCRIPT_DIR/plantillas/summit.conf" "$RUTA_CONFIG" "$RAIZ" "$MYSQL_SVC"
    chmod 644 "$RUTA_CONFIG"
    summit_ok "Creado $RUTA_CONFIG."
else
    printf 'Ya existía %s (no se tocó).\n' "$RUTA_CONFIG"
fi

# Configuración privada del backend
RUTA_APP="$RAIZ/app/config/application.properties"
EXISTIA_APP=0
[[ -f "$RUTA_APP" ]] && EXISTIA_APP=1
ADMIN_NUEVA="$(initialize_summit_config_app "$RUTA_APP" "$RAIZ")"
if [[ "$EXISTIA_APP" -eq 1 ]]; then
    printf 'Ya existía %s (se completó lo que faltaba).\n' "$RUTA_APP"
else
    summit_ok "Creado $RUTA_APP (privado)."
fi
if [[ -n "$ADMIN_NUEVA" ]]; then
    printf '\n'
    summit_aviso '  Contraseña inicial del administrador de SUMMIT (admin@summit.com):'
    printf '      %s%s%s\n' "$_C_BLANCO" "$ADMIN_NUEVA" "$_C_RESET"
    summit_aviso '  Sirve para el primer ingreso; ahí el sistema pide elegir una propia. Anotala hasta entonces.'
    printf '\n'
fi

# Caddyfile
RUTA_CADDYFILE="$RAIZ/caddy/Caddyfile"
if [[ ! -f "$RUTA_CADDYFILE" ]]; then
    summit_require_cmd python3 "Instalalo con: sudo apt install python3"
    HOST_CORTO="$(hostname -s 2>/dev/null || hostname)"
    HOST_CORTO="${HOST_CORTO,,}"
    SITIOS=("https://localhost")
    [[ -n "$HOST_CORTO" && "$HOST_CORTO" != 'localhost' ]] && SITIOS+=("https://$HOST_CORTO")
    while IFS= read -r ip_addr; do
        [[ -n "$ip_addr" ]] && SITIOS+=("https://$ip_addr")
    done < <(get_summit_ips)
    LISTA_SITIOS="$(printf '%s, ' "${SITIOS[@]}")"
    LISTA_SITIOS="${LISTA_SITIOS%, }"

    python3 -c '
import sys
src, dst, raiz, sitios = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
with open(src, "r", encoding="utf-8") as f:
    txt = f.read()
txt = txt.replace("/opt/summit", raiz)
txt = txt.replace("{$SUMMIT_SITIO:https://localhost}", sitios)
with open(dst, "w", encoding="utf-8", newline="\n") as f:
    f.write(txt)
' "$SCRIPT_DIR/plantillas/Caddyfile" "$RUTA_CADDYFILE" "$RAIZ" "$LISTA_SITIOS"
    summit_ok "Creado $RUTA_CADDYFILE."
else
    printf 'Ya existía %s (no se tocó).\n' "$RUTA_CADDYFILE"
fi

printf '\n'
summit_info 'Siguiente paso: crear la base y los usuarios de MySQL con'
summit_info "    sudo $DESTINO_SCRIPTS/crear-usuarios-mysql.sh"
