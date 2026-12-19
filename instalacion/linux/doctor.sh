#!/usr/bin/env bash
# Chequeo rápido de SUMMIT: ¿están funcionando MySQL, el backend y la app?, ¿cuándo fue la última copia?, ¿hay lugar en disco?
# Códigos de salida: 0 = todo bien; 2 = hay avisos; 1 = hay problemas.

set -uo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: doctor.sh [opciones]

Revisa el estado completo de SUMMIT sin modificar nada.

Opciones:
  --config RUTA   Archivo summit.conf
  --elevar        Pide sudo si no sos root y espera Enter al terminar
  --pausa         Espera Enter al terminar
  -h, --help      Muestra esta ayuda
EOF
}

CONFIG=''
ELEVAR=0
PAUSA=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --config) CONFIG="${2:-}"; shift 2 ;;
        --elevar) ELEVAR=1; shift ;;
        --pausa)  PAUSA=1; shift ;;
        -h|--help) uso; exit 0 ;;
        *)        summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

if [[ "$ELEVAR" -eq 1 ]] && ! test_summit_admin; then
    start_summit_como_admin "$0" "$@"
fi

ERRORES_CNT=0
AVISOS_CNT=0

add_resultado() {
    local nivel="$1"
    local tema="$2"
    local texto="$3"
    local que_hacer="${4:-}"
    local color="$_C_GRIS"
    case "$nivel" in
        OK)    color="$_C_VERDE" ;;
        AVISO) color="$_C_AMARILLO"; AVISOS_CNT=$((AVISOS_CNT + 1)) ;;
        ERROR) color="$_C_ROJO"; ERRORES_CNT=$((ERRORES_CNT + 1)) ;;
    esac
    printf '%s[%-5s] %s: %s%s\n' "$color" "$nivel" "$tema" "$texto" "$_C_RESET"
    if [[ -n "$que_hacer" ]]; then
        printf '%s        -> %s%s\n' "$color" "$que_hacer" "$_C_RESET"
    fi
}

test_puerto() {
    local srv="$1"
    local puerto="$2"
    if command -v timeout >/dev/null 2>&1; then
        timeout 2 bash -c "exec 3<>/dev/tcp/$srv/$puerto" 2>/dev/null
    else
        python3 -c '
import socket, sys
s = socket.socket()
s.settimeout(2)
try:
    s.connect((sys.argv[1], int(sys.argv[2])))
    sys.exit(0)
except Exception:
    sys.exit(1)
finally:
    s.close()
' "$srv" "$puerto"
    fi
}

get_edad_texto() {
    local epoch="$1"
    local ahora
    ahora="$(date +%s)"
    local horas=$(( (ahora - epoch) / 3600 ))
    if [[ "$horas" -lt 1 ]]; then
        printf 'hace menos de una hora'
    elif [[ "$horas" -lt 48 ]]; then
        printf 'hace %d horas' "$horas"
    else
        printf 'hace %d días' "$((horas / 24))"
    fi
}

read_summit_config "$CONFIG" 1
EQUIPO="$(hostname -s 2>/dev/null || hostname)"
printf '\n'
summit_info "Chequeo de SUMMIT - $(date '+%d/%m/%Y %H:%M') - PC $EQUIPO"
if [[ -z "$CFG_RUTA_CONFIG" ]]; then
    add_resultado 'AVISO' 'Configuración' 'no encontré config/summit.conf: uso los valores por defecto (/opt/summit)' 'Corré preparar-pc.sh.'
fi
if ! test_summit_admin; then
    add_resultado 'INFO' 'Permisos' 'sin root: algunas cosas (copias, claves) pueden no verse' 'Ejecutá con sudo.'
fi

# --- MySQL
if ! command -v systemctl >/dev/null 2>&1 || ! systemctl list-unit-files "${CFG_MYSQL_SERVICIO}.service" 2>/dev/null | grep -q "^${CFG_MYSQL_SERVICIO}\.service"; then
    add_resultado 'ERROR' 'MySQL' "no existe el servicio $CFG_MYSQL_SERVICIO" 'Revisá MYSQL_SERVICIO en config/summit.conf o instalá MySQL.'
elif ! systemctl is-active --quiet "${CFG_MYSQL_SERVICIO}.service" 2>/dev/null; then
    ESTADO_MYSQL="$(systemctl is-active "${CFG_MYSQL_SERVICIO}.service" 2>/dev/null || echo 'inactivo')"
    add_resultado 'ERROR' 'MySQL' "el servicio $CFG_MYSQL_SERVICIO está $ESTADO_MYSQL" "sudo systemctl start $CFG_MYSQL_SERVICIO  (mirá sudo journalctl -u $CFG_MYSQL_SERVICIO -n 50)."
elif ! test_puerto "$CFG_MYSQL_SERVIDOR" "$CFG_MYSQL_PUERTO"; then
    add_resultado 'ERROR' 'MySQL' "el servicio corre pero no atiende en ${CFG_MYSQL_SERVIDOR}:${CFG_MYSQL_PUERTO}" "Reiniciá el servicio: sudo systemctl restart $CFG_MYSQL_SERVICIO."
else
    add_resultado 'OK' 'MySQL' "funcionando (servicio $CFG_MYSQL_SERVICIO, puerto $CFG_MYSQL_PUERTO)"
fi

if command -v ss >/dev/null 2>&1; then
    if ss -tlnH "sport = :$CFG_MYSQL_PUERTO" 2>/dev/null | grep -qE '(0\.0\.0\.0|\*|\[::\]):'; then
        add_resultado 'AVISO' 'MySQL' 'acepta conexiones desde la red, no solo desde esta PC' 'Agregá bind-address=127.0.0.1 en [mysqld] de /etc/mysql/mysql.conf.d/mysqld.cnf y reiniciá MySQL.'
    fi
fi

# --- Backend
EXISTE_SVC_BACKEND=0
ACTIVO_SVC_BACKEND=0
if command -v systemctl >/dev/null 2>&1 && systemctl list-unit-files "${CFG_SERVICIO_BACKEND}.service" 2>/dev/null | grep -q "^${CFG_SERVICIO_BACKEND}\.service"; then
    EXISTE_SVC_BACKEND=1
    systemctl is-active --quiet "${CFG_SERVICIO_BACKEND}.service" 2>/dev/null && ACTIVO_SVC_BACKEND=1
fi

get_summit_respuesta_http "${CFG_URL_BACKEND%/}/api/planes" 5
if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 ]]; then
    DETALLE="responde en $CFG_URL_BACKEND"
    if [[ "$EXISTE_SVC_BACKEND" -eq 1 ]]; then
        DETALLE+=" (servicio $CFG_SERVICIO_BACKEND)"
    else
        DETALLE+=' (no está instalado como servicio)'
    fi
    add_resultado 'OK' 'Backend' "$DETALLE"
elif [[ "$ACTIVO_SVC_BACKEND" -eq 1 ]]; then
    add_resultado 'AVISO' 'Backend' 'el servicio corre pero todavía no responde (tarda unos 30 segundos en arrancar)' "Esperá un minuto y volvé a chequear. Si sigue así, mirá $CFG_CARPETA_REGISTROS/summit-backend.log."
elif [[ "$EXISTE_SVC_BACKEND" -eq 1 ]]; then
    ESTADO_B="$(systemctl is-active "${CFG_SERVICIO_BACKEND}.service" 2>/dev/null || echo 'inactivo')"
    add_resultado 'ERROR' 'Backend' "el servicio $CFG_SERVICIO_BACKEND está $ESTADO_B" "sudo systemctl start $CFG_SERVICIO_BACKEND. El motivo queda en $CFG_CARPETA_REGISTROS/summit-backend.log."
else
    add_resultado 'ERROR' 'Backend' "no está instalado como servicio ni responde en $CFG_URL_BACKEND" 'Instalalo con instalar-servicios.sh.'
fi

if [[ "$EXISTE_SVC_BACKEND" -eq 1 ]]; then
    EXEC_START="$(systemctl show -p ExecStart --value "${CFG_SERVICIO_BACKEND}.service" 2>/dev/null || true)"
    if [[ "$EXEC_START" =~ path=([^[:space:]]+/java) ]]; then
        JAVA_SVC="${BASH_REMATCH[1]}"
        if [[ ! -x "$JAVA_SVC" ]]; then
            add_resultado 'ERROR' 'Java' "el servicio usa $JAVA_SVC, que ya no existe (¿se actualizó Java?)" 'Corré de nuevo instalar-servicios.sh: toma el Java instalado ahora.'
        fi
    fi
fi

# --- App (Caddy)
EXISTE_SVC_WEB=0
ACTIVO_SVC_WEB=0
if command -v systemctl >/dev/null 2>&1 && systemctl list-unit-files "${CFG_SERVICIO_WEB}.service" 2>/dev/null | grep -q "^${CFG_SERVICIO_WEB}\.service"; then
    EXISTE_SVC_WEB=1
    systemctl is-active --quiet "${CFG_SERVICIO_WEB}.service" 2>/dev/null && ACTIVO_SVC_WEB=1
fi

get_summit_respuesta_http "${CFG_URL_WEB%/}/" 5
if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 && "$SUMMIT_HTTP_ESTADO" == '200' ]] && grep -q 'id="root"' <<<"$SUMMIT_HTTP_CONTENIDO"; then
    add_resultado 'OK' 'App' "se ve en $CFG_URL_WEB"
    get_summit_respuesta_http "${CFG_URL_WEB%/}/api/planes" 5
    if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 && ",200,401,403," == *",$SUMMIT_HTTP_ESTADO,"* ]]; then
        add_resultado 'OK' 'App' 'llega al backend por /api'
    else
        add_resultado 'ERROR' 'App' 'se ve, pero /api no llega al backend' 'Revisá que el backend esté funcionando (arriba).'
    fi
elif [[ "$EXISTE_SVC_WEB" -eq 1 && "$ACTIVO_SVC_WEB" -eq 0 ]]; then
    ESTADO_W="$(systemctl is-active "${CFG_SERVICIO_WEB}.service" 2>/dev/null || echo 'inactivo')"
    add_resultado 'ERROR' 'App' "el servicio $CFG_SERVICIO_WEB está $ESTADO_W" "sudo systemctl start $CFG_SERVICIO_WEB. El motivo queda en $CFG_CARPETA_REGISTROS/summit-web.log."
elif [[ "$EXISTE_SVC_WEB" -eq 0 ]]; then
    add_resultado 'ERROR' 'App' "no responde en $CFG_URL_WEB y no está instalado el servicio $CFG_SERVICIO_WEB" 'Instalalo con instalar-servicios.sh.'
else
    add_resultado 'ERROR' 'App' "no responde bien en $CFG_URL_WEB ($SUMMIT_HTTP_ERROR)" "Mirá $CFG_CARPETA_REGISTROS/summit-web.log."
fi

# --- Ajustes de seguridad
CADDYFILE_INST="$CFG_RAIZ/caddy/Caddyfile"
if [[ -f "$CADDYFILE_INST" ]] && command -v python3 >/dev/null 2>&1; then
    PEND_OUT=''
    RC_CF=0
    PEND_OUT="$(update_summit_caddyfile_texto "$CADDYFILE_INST" '-' 2>&1)" || RC_CF=$?
    if [[ "$RC_CF" -ne 0 ]]; then
        add_resultado 'AVISO' 'Seguridad web' "${PEND_OUT#ERROR:}" 'Revisá el Caddyfile.'
    elif [[ -z "$PEND_OUT" ]]; then
        add_resultado 'OK' 'Seguridad web' 'CSP activa y rutas de la cámara cerradas a la red'
    else
        add_resultado 'AVISO' 'Seguridad web' "faltan ajustes en el Caddyfile: $(tr '\n' '; ' <<<"$PEND_OUT")" 'Corré actualizar.sh, que los aplica solo.'
    fi
fi

RUTA_APP="$(get_summit_ruta_config_app)"
if [[ -f "$RUTA_APP" ]]; then
    ESQUEMA="$(get_summit_propiedad "$RUTA_APP" 'spring.jpa.hibernate.ddl-auto' || true)"
    if [[ "$ESQUEMA" == 'validate' ]]; then
        add_resultado 'OK' 'Esquema' 'la base la cambian solo las migraciones (validate)'
    else
        add_resultado 'INFO' 'Esquema' "spring.jpa.hibernate.ddl-auto está en ${ESQUEMA:-update (el valor del programa)}" 'actualizar.sh lo pasa a validate después de arrancar bien la versión nueva.'
    fi
fi

# --- Copias de seguridad
SIN_PERMISO=0
COPIAS_LISTA=()
if [[ -d "$CFG_CARPETA_COPIAS" ]]; then
    if [[ ! -r "$CFG_CARPETA_COPIAS" || ! -x "$CFG_CARPETA_COPIAS" ]]; then
        SIN_PERMISO=1
    else
        while IFS= read -r linea; do
            [[ -n "$linea" ]] && COPIAS_LISTA+=("$linea")
        done < <(get_summit_copias "$CFG_CARPETA_COPIAS")
    fi
fi

if [[ "$SIN_PERMISO" -eq 1 ]]; then
    add_resultado 'AVISO' 'Copias' "no tengo permiso para ver $CFG_CARPETA_COPIAS" 'Ejecutá doctor.sh con sudo.'
elif [[ ! -d "$CFG_CARPETA_COPIAS" ]]; then
    add_resultado 'ERROR' 'Copias' "no existe la carpeta $CFG_CARPETA_COPIAS: todavía no se hizo ninguna copia" 'Corré copia-de-seguridad.sh.'
elif [[ "${#COPIAS_LISTA[@]}" -eq 0 ]]; then
    add_resultado 'ERROR' 'Copias' "no hay ninguna copia en $CFG_CARPETA_COPIAS" 'Hacé una ahora con copia-de-seguridad.sh y revisá que el timer esté programado.'
else
    ULTIMA_EPOCH="${COPIAS_LISTA[0]%%$'\t'*}"
    ULTIMA_RUTA="${COPIAS_LISTA[0]#*$'\t'}"
    TOTAL_BYTES=0
    for item in "${COPIAS_LISTA[@]}"; do
        r="${item#*$'\t'}"
        sz="$(stat -c '%s' "$r" 2>/dev/null || echo 0)"
        TOTAL_BYTES=$((TOTAL_BYTES + sz))
    done
    ULTIMA_SZ="$(stat -c '%s' "$ULTIMA_RUTA" 2>/dev/null || echo 0)"
    TEXTO="la última es de $(get_edad_texto "$ULTIMA_EPOCH") ($(basename "$ULTIMA_RUTA"), $(format_summit_tamano "$ULTIMA_SZ")); hay ${#COPIAS_LISTA[@]} en la PC ($(format_summit_tamano "$TOTAL_BYTES"))"
    EDAD_H=$(( ($(date +%s) - ULTIMA_EPOCH) / 3600 ))
    if [[ "$EDAD_H" -gt "$CFG_HORAS_AVISO_COPIA" ]]; then
        add_resultado 'ERROR' 'Copias' "$TEXTO" "Hace más de $CFG_HORAS_AVISO_COPIA horas que no se hace una copia: mirá $CFG_CARPETA_REGISTROS/copias.log."
    else
        add_resultado 'OK' 'Copias' "$TEXTO"
    fi
fi

RUTA_ESTADO="$CFG_CARPETA_COPIAS/estado-copias.json"
if [[ -r "$RUTA_ESTADO" ]] && command -v python3 >/dev/null 2>&1; then
    IFS=$'\t' read -r EST_RES EST_FEC EST_MSG < <(
        python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d.get("resultado",""), d.get("fecha",""), d.get("mensaje",""), sep="\t")' "$RUTA_ESTADO" 2>/dev/null || true
    )
    if [[ "$EST_RES" == 'error' ]]; then
        F_EST="$(date -d "$EST_FEC" '+%d/%m %H:%M' 2>/dev/null || echo "$EST_FEC")"
        add_resultado 'ERROR' 'Copias' "la última vez que corrió ($F_EST) falló: $EST_MSG" "Detalle en $CFG_CARPETA_REGISTROS/copias.log."
    elif [[ "$EST_RES" == 'con avisos' ]]; then
        add_resultado 'AVISO' 'Copias' "la última copia salió con avisos: $EST_MSG"
    fi
fi

if [[ -n "$CFG_DESTINO_EXTERNO" ]]; then
    NO_MONTADO=0
    if [[ "$CFG_DESTINO_EXTERNO" =~ ^/(mnt|media)/[^/]+ ]] && command -v mountpoint >/dev/null 2>&1; then
        if ! mountpoint -q "${BASH_REMATCH[0]}" 2>/dev/null; then
            NO_MONTADO=1
            add_resultado 'AVISO' 'Copia externa' "el disco ${BASH_REMATCH[0]} no está montado ($CFG_DESTINO_EXTERNO)" 'Conectá el disco: la próxima copia se guarda también ahí.'
        fi
    fi
    if [[ "$NO_MONTADO" -eq 0 ]]; then
        EXT_LISTA=()
        while IFS= read -r linea; do [[ -n "$linea" ]] && EXT_LISTA+=("$linea"); done < <(get_summit_copias "$CFG_DESTINO_EXTERNO")
        if [[ "${#EXT_LISTA[@]}" -eq 0 ]]; then
            add_resultado 'AVISO' 'Copia externa' "todavía no hay copias en $CFG_DESTINO_EXTERNO"
        else
            EXT_EP="${EXT_LISTA[0]%%$'\t'*}"
            EXT_H=$(( ($(date +%s) - EXT_EP) / 3600 ))
            if [[ "$EXT_H" -gt "$CFG_HORAS_AVISO_COPIA" ]]; then
                add_resultado 'AVISO' 'Copia externa' "la última en $CFG_DESTINO_EXTERNO es de $(get_edad_texto "$EXT_EP")" '¿Estuvo desconectado el disco o apagada la sincronización?'
            else
                add_resultado 'OK' 'Copia externa' "la última en $CFG_DESTINO_EXTERNO es de $(get_edad_texto "$EXT_EP")"
            fi
        fi
    fi
else
    add_resultado 'AVISO' 'Copia externa' 'no hay destino externo: si la PC se rompe o se la roban, se pierden también las copias' 'Configurá DESTINO_EXTERNO en config/summit.conf (disco USB montado o carpeta sincronizada).'
fi

if [[ -r "$CFG_ARCHIVO_SECRETOS" ]]; then
    if (read_summit_secretos "$CFG_ARCHIVO_SECRETOS") 2>/dev/null; then
        read_summit_secretos "$CFG_ARCHIVO_SECRETOS"
        if [[ -z "${SUMMIT_SECRETOS[ClaveCifrado]:-}" || -z "${SUMMIT_SECRETOS[MysqlClave]:-}" ]]; then
            add_resultado 'ERROR' 'Claves' "faltan claves en $CFG_ARCHIVO_SECRETOS" 'Corré crear-usuarios-mysql.sh y guardar-clave-copias.sh.'
        fi
    else
        add_resultado 'INFO' 'Claves' "no pude descifrar $CFG_ARCHIVO_SECRETOS"
    fi
elif [[ -e "$CFG_ARCHIVO_SECRETOS" ]]; then
    add_resultado 'INFO' 'Claves' "sin permiso para leer $CFG_ARCHIVO_SECRETOS (ejecutá con sudo)"
fi

# --- Tarea programada (systemd timer)
if command -v systemctl >/dev/null 2>&1; then
    if ! systemctl list-unit-files "${CFG_TAREA_COPIA}.timer" 2>/dev/null | grep -q "^${CFG_TAREA_COPIA}\.timer"; then
        add_resultado 'ERROR' 'Tarea' 'la copia automática no está programada' 'Programala con programar-copia.sh.'
    elif ! systemctl is-enabled --quiet "${CFG_TAREA_COPIA}.timer" 2>/dev/null; then
        add_resultado 'ERROR' 'Tarea' 'el timer de copia automática está deshabilitado' "sudo systemctl enable --now ${CFG_TAREA_COPIA}.timer"
    else
        PROX="$(systemctl show -p NextElapseUSecRealtime --value "${CFG_TAREA_COPIA}.timer" 2>/dev/null || true)"
        SVC_RES="$(systemctl show -p ExecMainStatus --value "${CFG_TAREA_COPIA}.service" 2>/dev/null || echo 0)"
        SVC_STATE="$(systemctl show -p Result --value "${CFG_TAREA_COPIA}.service" 2>/dev/null || echo 'success')"
        if [[ "$SVC_STATE" != 'success' && "$SVC_RES" != '0' && "$SVC_RES" != '2' ]]; then
            add_resultado 'AVISO' 'Tarea' "la última ejecución terminó con error (código $SVC_RES); próxima: ${PROX:-programada}" "Detalle en $CFG_CARPETA_REGISTROS/copias.log."
        else
            add_resultado 'OK' 'Tarea' "programada (${PROX:+próxima: $PROX})"
        fi
    fi
fi

# --- Disco
declare -A PUNTOS_VISTOS=()
for ruta_chk in "$CFG_RAIZ" "$CFG_CARPETA_COPIAS" /var/lib/mysql; do
    [[ -n "$ruta_chk" ]] || continue
    r_ex="$ruta_chk"
    while [[ "$r_ex" != '/' && ! -e "$r_ex" ]]; do r_ex="$(dirname "$r_ex")"; done
    [[ -e "$r_ex" ]] || continue
    mnt="$(df -P "$r_ex" 2>/dev/null | awk 'NR==2 {print $6}')"
    [[ -n "$mnt" && -z "${PUNTOS_VISTOS[$mnt]:-}" ]] || continue
    PUNTOS_VISTOS["$mnt"]=1
    LIBRE="$(get_summit_espacio_libre "$r_ex" || echo 0)"
    TOTAL="$(get_summit_espacio_total "$r_ex" || echo 0)"
    TEXTO="$mnt tiene $(format_summit_tamano "$LIBRE") libres de $(format_summit_tamano "$TOTAL")"
    MIN_BYTES=$(( CFG_ESPACIO_MINIMO_GB * 1073741824 ))
    if [[ "$LIBRE" -lt 1073741824 ]]; then
        add_resultado 'ERROR' 'Disco' "$TEXTO" 'Liberá espacio ya: sin lugar, MySQL y las copias dejan de funcionar.'
    elif [[ "$LIBRE" -lt "$MIN_BYTES" ]]; then
        add_resultado 'AVISO' 'Disco' "$TEXTO" 'Liberá espacio o bajá DIAS_RETENCION en config/summit.conf.'
    else
        add_resultado 'OK' 'Disco' "$TEXTO"
    fi
done

# --- Cifrado del disco (LUKS / dm-crypt)
R_DATOS="$CFG_RAIZ"
while [[ "$R_DATOS" != '/' && ! -e "$R_DATOS" ]]; do R_DATOS="$(dirname "$R_DATOS")"; done
DISP_RAIZ="$(df --output=source "$R_DATOS" 2>/dev/null | tail -n 1 || true)"
CIFRADO_OK=0
if [[ -n "$DISP_RAIZ" && -b "$DISP_RAIZ" ]] && command -v lsblk >/dev/null 2>&1; then
    if lsblk -s -no TYPE "$DISP_RAIZ" 2>/dev/null | grep -qx 'crypt'; then
        CIFRADO_OK=1
    fi
fi
if [[ "$CIFRADO_OK" -eq 1 ]]; then
    add_resultado 'OK' 'Cifrado' "$R_DATOS ($DISP_RAIZ) está en un volumen cifrado (LUKS/dm-crypt)"
else
    add_resultado 'AVISO' 'Cifrado' "$R_DATOS no parece estar cifrado con LUKS/dm-crypt: quien se lleve la PC o el disco puede leer los certificados médicos y la base" 'Usá cifrado de disco completo (LUKS) en el servidor del gimnasio.'
fi

# --- Ingreso facial (opcional)
CLAVE_FACIAL=''
[[ -f "$RUTA_APP" ]] && CLAVE_FACIAL="$(get_summit_propiedad "$RUTA_APP" 'FACIAL_CLAVE' || true)"
EXISTE_CAMARA=0
if command -v systemctl >/dev/null 2>&1 && systemctl list-unit-files "${CFG_TAREA_CAMARA}.service" 2>/dev/null | grep -q "^${CFG_TAREA_CAMARA}\.service"; then
    EXISTE_CAMARA=1
fi
if [[ -z "$CLAVE_FACIAL" && "$EXISTE_CAMARA" -eq 0 ]]; then
    add_resultado 'INFO' 'Facial' 'el ingreso por reconocimiento facial no está instalado (es opcional: se instala con instalar-facial.sh)'
elif [[ -z "$CLAVE_FACIAL" ]]; then
    add_resultado 'ERROR' 'Facial' "el servicio $CFG_TAREA_CAMARA existe pero el backend no tiene FACIAL_CLAVE" 'Corré instalar-facial.sh de nuevo: genera las claves y reinicia el backend.'
elif [[ "$EXISTE_CAMARA" -eq 0 ]]; then
    add_resultado 'AVISO' 'Facial' 'el backend tiene las claves pero el servicio de la cámara no está instalado' 'Corré sudo instalar-facial.sh.'
else
    USR_CAM="$(systemctl show -p User --value "${CFG_TAREA_CAMARA}.service" 2>/dev/null || echo 'desconocido')"
    if systemctl is-active --quiet "${CFG_TAREA_CAMARA}.service" 2>/dev/null; then
        add_resultado 'OK' 'Facial' "el servicio de la cámara está funcionando (usuario $USR_CAM)"
    elif ! systemctl is-enabled --quiet "${CFG_TAREA_CAMARA}.service" 2>/dev/null; then
        add_resultado 'ERROR' 'Facial' 'el servicio de la cámara está deshabilitado' "sudo systemctl enable --now $CFG_TAREA_CAMARA"
    else
        add_resultado 'AVISO' 'Facial' "el servicio de la cámara no está corriendo" "Arrancalo con: sudo systemctl start $CFG_TAREA_CAMARA. El ingreso por DNI sigue andando."
    fi
    LOG_CAM="$CFG_CARPETA_FACIAL/logs/camara.log"
    if [[ -r "$LOG_CAM" ]]; then
        ULT_CAM="$(tail -n 1 "$LOG_CAM" 2>/dev/null || true)"
        if [[ -n "$ULT_CAM" ]]; then
            if grep -qE 'no responde|no entrega|No se pudo abrir|Sin conexión' <<<"$ULT_CAM"; then
                add_resultado 'AVISO' 'Facial' "último mensaje del servicio: $ULT_CAM" 'Revisá que la cámara esté enchufada y que ningún otro programa la esté usando.'
            else
                add_resultado 'INFO' 'Facial' "último mensaje del servicio: $ULT_CAM"
            fi
        fi
    fi
    CARPETA_PANEL="$(get_summit_propiedad "$RUTA_APP" 'FACIAL_CARPETA_SERVICIO' || true)"
    if [[ -n "$CARPETA_PANEL" ]]; then
        add_resultado 'OK' 'Facial' 'el botón de la cámara del panel tiene configurada la carpeta del servicio'
    else
        add_resultado 'AVISO' 'Facial' 'el botón de la cámara del panel no tiene FACIAL_CARPETA_SERVICIO configurado' 'Corré sudo instalar-facial.sh --actualizar.'
    fi
    add_resultado 'INFO' 'Facial' 'FACIAL_CLAVE va dentro de cada copia de seguridad: restaurar-copia.sh la repone'
fi

# --- Memoria y asistente de IA (opcional)
MEM_TOTAL=0
MEM_LIBRE=0
if [[ -r /proc/meminfo ]]; then
    MEM_TOTAL=$(( $(awk '/^MemTotal:/ {print $2}' /proc/meminfo) * 1024 ))
    MEM_LIBRE=$(( $(awk '/^MemAvailable:/ {print $2}' /proc/meminfo) * 1024 ))
fi

get_summit_respuesta_http "${CFG_URL_OLLAMA%/}/api/tags" 3
if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 && "$SUMMIT_HTTP_ESTADO" == '200' ]] && command -v python3 >/dev/null 2>&1; then
    MODELOS="$(python3 -c 'import json,sys; d=json.loads(sys.stdin.read()); print("\n".join(m.get("name","") for m in d.get("models",[])))' <<<"$SUMMIT_HTTP_CONTENIDO" 2>/dev/null || true)"
    for modelo in "$CFG_MODELO_IA" "$CFG_MODELO_IA_TEXTO"; do
        [[ -n "$modelo" ]] || continue
        if grep -Fxq "$modelo" <<<"$MODELOS"; then
            add_resultado 'OK' 'IA' "Ollama funcionando, con el modelo $modelo"
        else
            add_resultado 'AVISO' 'IA' "Ollama funciona pero no tiene el modelo $modelo" "Descargalo con:  ollama pull $modelo"
        fi
    done
    if [[ "$MEM_TOTAL" -gt 0 && "$MEM_TOTAL" -lt 7516192768 ]]; then
        add_resultado 'AVISO' 'Memoria' "la PC tiene $(format_summit_tamano "$MEM_TOTAL") de RAM y la IA usa unos 4 GB" 'Con menos de 8 GB conviene apagar la IA (summit.ia.habilitada=false en app/config/application.properties): el OCR sigue leyendo los certificados legibles.'
    fi
else
    add_resultado 'INFO' 'IA' 'Ollama no está funcionando: SUMMIT anda igual; el OCR lee los certificados legibles (la IA es opcional)'
fi
if [[ "$MEM_TOTAL" -gt 0 ]]; then
    add_resultado 'INFO' 'Memoria' "$(format_summit_tamano "$MEM_TOTAL") de RAM, $(format_summit_tamano "$MEM_LIBRE") disponibles ahora"
fi

# --- Resumen
printf '\n'
CODIGO=0
if [[ "$ERRORES_CNT" -gt 0 ]]; then
    summit_error "Resultado: $ERRORES_CNT problema(s) y $AVISOS_CNT aviso(s). Seguí las indicaciones de cada uno (->)."
    CODIGO=1
elif [[ "$AVISOS_CNT" -gt 0 ]]; then
    summit_aviso "Resultado: funciona, con $AVISOS_CNT aviso(s)."
    CODIGO=2
else
    summit_ok 'Resultado: todo bien.'
    CODIGO=0
fi

if [[ "$PAUSA" -eq 1 ]]; then
    read -r -p 'Apretá Enter para cerrar' _ || true
fi
exit "$CODIGO"
