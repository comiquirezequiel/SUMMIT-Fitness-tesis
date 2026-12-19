#!/usr/bin/env bash
# Instala (o quita) los dos servicios systemd de SUMMIT en Linux, que arrancan solos al prender la PC.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: instalar-servicios.sh [opciones]

Instala dos servicios systemd:
  summit-backend  el backend (java -jar app/summit-backend.jar). Arranca después de MySQL.
  summit-web      Caddy: muestra la app (carpeta web) y le pasa /api al backend.

Cada servicio corre con su propio usuario sin privilegios (summit-backend y summit-web)
y registra su salida en logs/ con rotación diaria (logrotate, 30 días).

Opciones:
  --config RUTA          Archivo summit.conf
  --quitar               Detiene y borra los dos servicios (no borra archivos de datos)
  --java RUTA            Binario java a usar (por defecto el de JAVA_HOME o PATH)
  --memoria-maxima VAL   Memoria máxima del backend (por defecto 1g, ej: 512m, 2g)
  --simular              Verifica requisitos y muestra qué haría sin crear/cambiar servicios
  -h, --help             Muestra esta ayuda
EOF
}

CONFIG=''
QUITAR=0
JAVA_ARG=''
MEMORIA_MAXIMA='1g'
SIMULAR=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --config)         CONFIG="${2:-}"; shift 2 ;;
        --quitar)         QUITAR=1; shift ;;
        --java)           JAVA_ARG="${2:-}"; shift 2 ;;
        --memoria-maxima) MEMORIA_MAXIMA="${2:-}"; shift 2 ;;
        --simular)        SIMULAR=1; shift ;;
        -h|--help)        uso; exit 0 ;;
        *)                summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

[[ "$MEMORIA_MAXIMA" =~ ^[0-9]+[mg]$ ]] || summit_die "Memoria máxima inválida: '$MEMORIA_MAXIMA' (ejemplo: 1g o 512m)."

wait_summit_url() {
    local url="$1"
    local seg="$2"
    local estados_csv="$3"
    local limite=$(( $(date +%s) + seg ))
    while [[ "$(date +%s)" -lt "$limite" ]]; do
        get_summit_respuesta_http "$url" 5
        if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 && ",$estados_csv," == *",$SUMMIT_HTTP_ESTADO,"* ]]; then
            return 0
        fi
        sleep 3
    done
    return 1
}

ensure_system_user() {
    local usr="$1"
    if id "$usr" >/dev/null 2>&1; then
        return 0
    fi
    if [[ "$SIMULAR" -eq 1 ]]; then
        printf '  [simulación] crearía el usuario de sistema %s\n' "$usr"
        return 0
    fi
    local nologin='/usr/sbin/nologin'
    [[ -x "$nologin" ]] || nologin='/sbin/nologin'
    [[ -x "$nologin" ]] || nologin='/bin/false'
    useradd --system --no-create-home --shell "$nologin" --comment "SUMMIT service $usr" "$usr"
    summit_ok "Usuario de sistema $usr creado."
}

remove_summit_servicio() {
    local nombre="$1"
    local unit="/etc/systemd/system/${nombre}.service"
    if [[ ! -f "$unit" ]] && ! systemctl list-unit-files "${nombre}.service" 2>/dev/null | grep -q "^${nombre}\.service"; then
        return 1
    fi
    systemctl stop "${nombre}.service" 2>/dev/null || true
    systemctl disable "${nombre}.service" 2>/dev/null || true
    rm -f "$unit"
    return 0
}

CADDY_VERSION='2.11.7'

test_caddy_moderno() {
    local bin="$1"
    [[ -x "$bin" ]] || return 1
    local salida major minor
    salida="$("$bin" version 2>/dev/null | head -n 1 || true)"
    if [[ "$salida" =~ v?([0-9]+)\.([0-9]+) ]]; then
        major="${BASH_REMATCH[1]}"
        minor="${BASH_REMATCH[2]}"
        if [[ "$major" -gt 2 || ( "$major" -eq 2 && "$minor" -ge 8 ) ]]; then
            return 0
        fi
    fi
    return 1
}

install_summit_caddy() {
    local carpeta="$1"
    local destino="$carpeta/caddy"

    if test_caddy_moderno "$destino"; then
        printf '%s\n' "$destino"
        return 0
    fi
    local sys_caddy=''
    sys_caddy="$(command -v caddy 2>/dev/null || true)"
    if [[ -n "$sys_caddy" ]] && test_caddy_moderno "$sys_caddy"; then
        printf '%s\n' "$sys_caddy"
        return 0
    fi
    if [[ -n "$sys_caddy" ]]; then
        summit_aviso "El Caddy del sistema ($sys_caddy) es una versión vieja (< 2.8) que no soporta todas las opciones de seguridad de SUMMIT. Descargando Caddy $CADDY_VERSION oficial..." >&2
    else
        printf 'Descargando Caddy %s oficial...\n' "$CADDY_VERSION" >&2
    fi

    summit_require_cmd curl 'Instalalo con: sudo apt install curl'
    summit_require_cmd tar 'Instalalo con: sudo apt install tar'
    summit_require_cmd python3 'Instalalo con: sudo apt install python3'

    local uname_arch arch
    uname_arch="$(uname -m)"
    case "$uname_arch" in
        x86_64|amd64)  arch='amd64' ;;
        aarch64|arm64) arch='arm64' ;;
        armv7l)        arch='armv7' ;;
        *)             summit_die "Arquitectura no soportada automáticamente para descargar Caddy: $uname_arch." ;;
    esac

    local archivo="caddy_${CADDY_VERSION}_linux_${arch}.tar.gz"
    local base_url="https://github.com/caddyserver/caddy/releases/download/v${CADDY_VERSION}"
    local tmp
    tmp="$(mktemp -d)"
    if ! curl -fsSL "$base_url/$archivo" -o "$tmp/$archivo" || ! curl -fsSL "$base_url/caddy_${CADDY_VERSION}_checksums.txt" -o "$tmp/checksums.txt"; then
        rm -rf "$tmp"
        summit_die "No se pudo descargar Caddy $CADDY_VERSION desde GitHub."
    fi

    if ! python3 -c '
import hashlib, sys
tar_path, sums_path, target = sys.argv[1], sys.argv[2], sys.argv[3]
expected = None
with open(sums_path, "r", encoding="utf-8") as f:
    for line in f:
        parts = line.strip().split()
        if len(parts) >= 2 and parts[-1].lstrip("*") == target:
            expected = parts[0].lower()
            break
if not expected:
    sys.exit(2)
algo = "sha512" if len(expected) == 128 else "sha256"
h = hashlib.new(algo)
with open(tar_path, "rb") as f:
    for chunk in iter(lambda: f.read(1048576), b""):
        h.update(chunk)
if h.hexdigest().lower() != expected:
    sys.exit(1)
' "$tmp/$archivo" "$tmp/checksums.txt" "$archivo"; then
        rm -rf "$tmp"
        summit_die "La descarga de Caddy $CADDY_VERSION no pasó la verificación de huella criptográfica: no se usa."
    fi

    tar -xzf "$tmp/$archivo" -C "$tmp" caddy
    mkdir -p "$carpeta"
    install -m 0755 "$tmp/caddy" "$destino"
    rm -rf "$tmp"

    if ! test_caddy_moderno "$destino"; then
        summit_die "El binario descargado en $destino no respondió como se esperaba."
    fi
    summit_ok "Caddy $CADDY_VERSION instalado en $destino (huella verificada)." >&2
    printf '%s\n' "$destino"
}

install_caddy_trust() {
    local cert="$1"
    if command -v update-ca-certificates >/dev/null 2>&1 && [[ -d /usr/local/share/ca-certificates ]]; then
        cp -f "$cert" /usr/local/share/ca-certificates/summit-caddy.crt
        update-ca-certificates >/dev/null
    elif command -v update-ca-trust >/dev/null 2>&1 && [[ -d /etc/pki/ca-trust/source/anchors ]]; then
        cp -f "$cert" /etc/pki/ca-trust/source/anchors/summit-caddy.crt
        update-ca-trust extract >/dev/null
    elif command -v trust >/dev/null 2>&1; then
        trust anchor "$cert" >/dev/null
    else
        summit_aviso "No pude instalar automáticamente el certificado raíz en el almacén del sistema; agregalo a mano desde $cert."
        return 0
    fi
    summit_ok 'Certificado de https instalado en el almacén de confianza de esta PC.'
}

if [[ "$SIMULAR" -eq 0 ]]; then
    assert_summit_admin 'instalar servicios systemd'
fi
summit_require_cmd systemctl 'Se requiere systemd para administrar los servicios.'

read_summit_config "$CONFIG"
RAIZ="$CFG_RAIZ"
CARPETA_APP="$RAIZ/app"
CARPETA_WEB="$RAIZ/web"
CARPETA_CADDY="$RAIZ/caddy"
CARPETA_LOGS="$CFG_CARPETA_REGISTROS"
NOMBRE_BACKEND="$CFG_SERVICIO_BACKEND"
NOMBRE_WEB="$CFG_SERVICIO_WEB"

if [[ "$QUITAR" -eq 1 ]]; then
    for nombre in "$NOMBRE_WEB" "$NOMBRE_BACKEND"; do
        if [[ "$SIMULAR" -eq 1 ]]; then
            printf '  [simulación] detendría y borraría el servicio %s\n' "$nombre"
            continue
        fi
        if remove_summit_servicio "$nombre"; then
            summit_ok "Servicio $nombre borrado."
        else
            printf 'No había servicio %s.\n' "$nombre"
        fi
    done
    if [[ "$SIMULAR" -eq 0 ]]; then
        rm -f /etc/logrotate.d/summit
        systemctl daemon-reload
    fi
    exit 0
fi

# --- Verificaciones previas
JAR="$CARPETA_APP/summit-backend.jar"
CONFIG_APP="$CARPETA_APP/config/application.properties"
CADDYFILE="$CARPETA_CADDY/Caddyfile"

[[ -f "$JAR" ]] || summit_die "Falta $JAR: compilá SUMMIT primero (compilar.sh --salida $RAIZ)."
[[ -f "$CARPETA_WEB/index.html" ]] || summit_die "Falta la app compilada en $CARPETA_WEB (compilar.sh --salida $RAIZ)."
[[ -f "$CONFIG_APP" ]] || summit_die "Falta $CONFIG_APP (preparar-pc.sh)."
for obligatoria in DB_USERNAME DB_PASSWORD JWT_SECRET; do
    [[ -n "$(get_summit_propiedad "$CONFIG_APP" "$obligatoria")" ]] || summit_die "Falta $obligatoria en $CONFIG_APP (crear-usuarios-mysql.sh y preparar-pc.sh la completan)."
done
[[ -f "$CADDYFILE" ]] || summit_die "Falta $CADDYFILE (preparar-pc.sh)."

if ! systemctl list-unit-files "${CFG_MYSQL_SERVICIO}.service" 2>/dev/null | grep -q "^${CFG_MYSQL_SERVICIO}\.service"; then
    summit_die "No existe el servicio de MySQL $CFG_MYSQL_SERVICIO (revisá MYSQL_SERVICIO en $CFG_RUTA_CONFIG)."
fi

JAVA_BIN="$(get_summit_java "$JAVA_ARG")"
printf 'Java: %s\n' "$JAVA_BIN"

CADDY_BIN="$(install_summit_caddy "$CARPETA_CADDY")"
printf 'Caddy: %s (%s)\n' "$CADDY_BIN" "$("$CADDY_BIN" version 2>/dev/null | head -n 1)"

if ! VAL_OUT="$("$CADDY_BIN" validate --config "$CADDYFILE" --adapter caddyfile 2>&1)"; then
    summit_die "El Caddyfile tiene un error: $(tail -n 2 <<<"$VAL_OUT" | tr '\n' ' ')"
fi
printf 'Caddyfile válido.\n'

# Verificar puertos libres (si no los ocupa ya nuestro propio summit-web)
CON_HTTPS=0
[[ "$CFG_URL_WEB" == https:* ]] && CON_HTTPS=1
PUERTO_WEB=80
[[ "$CON_HTTPS" -eq 1 ]] && PUERTO_WEB=443
if [[ "$CFG_URL_WEB" =~ :([0-9]+)/?$ ]]; then
    PUERTO_WEB="${BASH_REMATCH[1]}"
fi
PUERTOS=("$PUERTO_WEB")
[[ "$CON_HTTPS" -eq 1 && "$PUERTO_WEB" -ne 80 ]] && PUERTOS+=(80)

PID_WEB_ACTUAL=''
if systemctl is-active --quiet "${NOMBRE_WEB}.service" 2>/dev/null; then
    PID_WEB_ACTUAL="$(systemctl show -p MainPID --value "${NOMBRE_WEB}.service" 2>/dev/null || true)"
fi

if command -v ss >/dev/null 2>&1; then
    for puerto in "${PUERTOS[@]}"; do
        PIDS_OCUPADOS="$(ss -tlnpH "sport = :$puerto" 2>/dev/null | grep -oE 'pid=[0-9]+' | cut -d= -f2 | sort -u || true)"
        for pid in $PIDS_OCUPADOS; do
            [[ -n "$PID_WEB_ACTUAL" && "$pid" == "$PID_WEB_ACTUAL" ]] && continue
            PROC_NAME="$(ps -p "$pid" -o comm= 2>/dev/null || echo "PID $pid")"
            if [[ "$PROC_NAME" == 'caddy' ]] && systemctl is-active --quiet caddy.service 2>/dev/null; then
                summit_die "El puerto $puerto lo usa el servicio caddy por defecto. Deshabilitalo antes con: sudo systemctl disable --now caddy"
            fi
            summit_die "El puerto $puerto ya lo usa otro programa ($PROC_NAME, PID $pid). Cerralo: SUMMIT necesita los puertos ${PUERTOS[*]}."
        done
    done
fi

# --- Usuarios de sistema y carpetas
ensure_system_user 'summit-backend'
ensure_system_user 'summit-web'

CARPETA_TMP="$CARPETA_APP/tmp"
if [[ "$SIMULAR" -eq 0 ]]; then
    mkdir -p "$CARPETA_TMP" "$CARPETA_LOGS" "$CARPETA_CADDY/datos"
    chown root:summit-backend "$CARPETA_APP"
    chmod 750 "$CARPETA_APP"
    chown root:summit-backend "$JAR"
    chmod 640 "$JAR"
    chown -R root:summit-backend "$CARPETA_APP/config"
    chmod 750 "$CARPETA_APP/config"
    chmod 640 "$CONFIG_APP"
    chown -R summit-backend:summit-backend "$CARPETA_TMP"
    chmod 750 "$CARPETA_TMP"
    PADRE_UPLOADS="$(dirname "${CFG_CARPETA_UPLOADS%/}")"
    mkdir -p "$CFG_CARPETA_UPLOADS"
    chown root:summit-backend "$PADRE_UPLOADS"
    chmod 750 "$PADRE_UPLOADS"
    chown -R summit-backend:summit-backend "$CFG_CARPETA_UPLOADS"
    chmod 750 "$CFG_CARPETA_UPLOADS"

    chown root:summit-web "$CARPETA_CADDY"
    chmod 750 "$CARPETA_CADDY"
    chown root:summit-web "$CADDYFILE"
    chmod 640 "$CADDYFILE"
    chown -R summit-web:summit-web "$CARPETA_CADDY/datos"
    chmod 700 "$CARPETA_CADDY/datos"
    chown -R root:summit-web "$CARPETA_WEB"
    chmod -R u=rwX,g=rX,o= "$CARPETA_WEB"

    chown root:root "$CARPETA_LOGS"
    chmod 700 "$CARPETA_LOGS"
fi

# --- Unidades systemd
UNIT_BACKEND="/etc/systemd/system/${NOMBRE_BACKEND}.service"
UNIT_WEB="/etc/systemd/system/${NOMBRE_WEB}.service"

BACKEND_CONTENT="[Unit]
Description=SUMMIT - Backend (Java)
After=network-online.target ${CFG_MYSQL_SERVICIO}.service
Wants=network-online.target
Requires=${CFG_MYSQL_SERVICIO}.service

[Service]
Type=simple
User=summit-backend
Group=summit-backend
WorkingDirectory=${CARPETA_APP}
ExecStart=${JAVA_BIN} -Xms256m -Xmx${MEMORIA_MAXIMA} -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Djava.io.tmpdir=${CARPETA_TMP} -Dpdfbox.fontcache=${CARPETA_TMP} -jar ${JAR}
SuccessExitStatus=143
TimeoutStopSec=30
Restart=on-failure
RestartSec=10
StandardOutput=append:${CARPETA_LOGS}/summit-backend.log
StandardError=append:${CARPETA_LOGS}/summit-backend.log
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
"

WEB_CONTENT="[Unit]
Description=SUMMIT - Web (Caddy)
After=network-online.target

[Service]
Type=simple
User=summit-web
Group=summit-web
AmbientCapabilities=CAP_NET_BIND_SERVICE
CapabilityBoundingSet=CAP_NET_BIND_SERVICE
WorkingDirectory=${CARPETA_CADDY}
ExecStart=${CADDY_BIN} run --config ${CADDYFILE} --adapter caddyfile
TimeoutStopSec=15
Restart=on-failure
RestartSec=5
StandardOutput=append:${CARPETA_LOGS}/summit-web.log
StandardError=append:${CARPETA_LOGS}/summit-web.log
NoNewPrivileges=true

[Install]
WantedBy=multi-user.target
"

if [[ "$SIMULAR" -eq 1 ]]; then
    printf '  [simulación] escribiría %s\n' "$UNIT_BACKEND"
    printf '  [simulación] escribiría %s\n' "$UNIT_WEB"
    printf '  [simulación] configuraría /etc/logrotate.d/summit\n'
    summit_aviso 'Simulación terminada: no se creó ni cambió ningún servicio.'
    exit 0
fi

printf '%s' "$BACKEND_CONTENT" > "$UNIT_BACKEND"
printf '%s' "$WEB_CONTENT" > "$UNIT_WEB"

cat > /etc/logrotate.d/summit <<EOF
${CARPETA_LOGS}/summit-backend.log ${CARPETA_LOGS}/summit-web.log {
    daily
    rotate 30
    missingok
    notifempty
    compress
    delaycompress
    copytruncate
}
EOF

systemctl daemon-reload
systemctl enable "${NOMBRE_BACKEND}.service" "${NOMBRE_WEB}.service" >/dev/null
systemctl restart "${NOMBRE_BACKEND}.service"
systemctl restart "${NOMBRE_WEB}.service"
summit_ok "Servicios $NOMBRE_BACKEND y $NOMBRE_WEB habilitados y arrancados."

printf 'Esperando que el backend termine de arrancar (hasta 3 minutos)...\n'
BACKEND_BIEN=0
if wait_summit_url "${CFG_URL_BACKEND%/}/api/planes" 180 '200,401,403'; then
    BACKEND_BIEN=1
fi

CERT_RECEPCION=''
if [[ "$CON_HTTPS" -eq 1 ]]; then
    RAIZ_CADDY="$CARPETA_CADDY/datos/pki/authorities/local/root.crt"
    LIMITE=$(( $(date +%s) + 30 ))
    while [[ ! -f "$RAIZ_CADDY" && "$(date +%s)" -lt "$LIMITE" ]]; do
        sleep 1
    done
    [[ -f "$RAIZ_CADDY" ]] || summit_die "Caddy no creó su certificado raíz ($RAIZ_CADDY). Mirá $CARPETA_LOGS/summit-web.log."
    install_caddy_trust "$RAIZ_CADDY"
    CERT_RECEPCION="$RAIZ/certificado-summit.crt"
    cp -f "$RAIZ_CADDY" "$CERT_RECEPCION"
    chmod 644 "$CERT_RECEPCION"
fi

WEB_BIEN=0
if wait_summit_url "${CFG_URL_WEB%/}/" 30 '200'; then
    WEB_BIEN=1
fi

[[ "$BACKEND_BIEN" -eq 1 ]] || summit_die "El backend no respondió. Mirá $CARPETA_LOGS/summit-backend.log."
[[ "$WEB_BIEN" -eq 1 ]]     || summit_die "La app no respondió en $CFG_URL_WEB. Mirá $CARPETA_LOGS/summit-web.log."

summit_ok 'SUMMIT está funcionando.'
printf '  En esta PC:          %s\n' "$CFG_URL_WEB"
ESQUEMA='http'
PUERTO_DEF=80
if [[ "$CON_HTTPS" -eq 1 ]]; then
    ESQUEMA='https'
    PUERTO_DEF=443
fi
SUFIJO=''
[[ "$PUERTO_WEB" -ne "$PUERTO_DEF" ]] && SUFIJO=":$PUERTO_WEB"
HOST_CORTO="$(hostname -s 2>/dev/null || hostname)"
HOST_CORTO="${HOST_CORTO,,}"
while IFS= read -r ip_addr; do
    [[ -n "$ip_addr" ]] && printf '  Desde otras PC:      %s://%s%s   (o %s://%s%s)\n' "$ESQUEMA" "$ip_addr" "$SUFIJO" "$ESQUEMA" "$HOST_CORTO" "$SUFIJO"
done < <(get_summit_ips)
printf '  Para que las otras PC entren, abrí el puerto %s en el firewall (ej. ufw allow %s/tcp).\n' "$PUERTO_WEB" "$PUERTO_WEB"
if [[ -n "$CERT_RECEPCION" ]]; then
    printf '  Y en cada PC de recepción, instalá el certificado %s.\n' "$CERT_RECEPCION"
fi
