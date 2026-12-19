#!/usr/bin/env bash
# Funciones compartidas por los scripts de instalación y de copias de SUMMIT en Linux.
# No se ejecuta sola: los demás scripts la cargan con:
#   SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
#   source "$SCRIPT_DIR/comun.sh"

# Evita recargar si ya se cargó
if [[ -n "${_SUMMIT_COMUN_CARGADO:-}" ]]; then
    return 0
fi
_SUMMIT_COMUN_CARGADO=1

SUMMIT_VERSION_SCRIPTS='1.0'
# "Sal" extra para el cifrado local de secretos: vincula el archivo a esta máquina
SUMMIT_ENTROPIA='SUMMIT-secretos-copias-v1'
SUMMIT_ARCHIVO_REGISTRO=''

# Colores (solo si la salida es una terminal)
if [[ -t 1 ]]; then
    _C_ROJO=$'\033[0;31m'
    _C_VERDE=$'\033[0;32m'
    _C_AMARILLO=$'\033[0;33m'
    _C_CIAN=$'\033[0;36m'
    _C_GRIS=$'\033[0;37m'
    _C_BLANCO=$'\033[1;37m'
    _C_RESET=$'\033[0m'
else
    _C_ROJO='' _C_VERDE='' _C_AMARILLO='' _C_CIAN='' _C_GRIS='' _C_BLANCO='' _C_RESET=''
fi

summit_msg() {
    local color="$1"
    shift
    printf '%s%s%s\n' "$color" "$*" "$_C_RESET"
}

summit_ok()       { summit_msg "$_C_VERDE"    "$*"; }
summit_aviso()    { summit_msg "$_C_AMARILLO" "$*"; }
summit_error()    { summit_msg "$_C_ROJO"     "$*" >&2; }
summit_info()     { summit_msg "$_C_CIAN"     "$*"; }
summit_die()      {
    local msg="$*"
    SUMMIT_ULTIMO_ERROR="$msg"
    if [[ -n "${SUMMIT_ARCHIVO_REGISTRO:-}" ]]; then
        write_summit_registro "ERROR: $msg" 'ERROR'
    else
        summit_error "ERROR: $msg"
    fi
    exit 1
}

summit_require_cmd() {
    local cmd="$1"
    local consejo="${2:-}"
    if ! command -v "$cmd" >/dev/null 2>&1; then
        if [[ -n "$consejo" ]]; then
            summit_die "No encontré '$cmd'. $consejo"
        else
            summit_die "No encontré el programa requerido '$cmd'."
        fi
    fi
}

# ---------------------------------------------------------------------------------------------------------------
# Administrador (root)
# ---------------------------------------------------------------------------------------------------------------

test_summit_admin() {
    [[ "${EUID:-$(id -u)}" -eq 0 ]]
}

assert_summit_admin() {
    local para="${1:-esto}"
    if ! test_summit_admin; then
        summit_die "Para $para hace falta ejecutar como root (usá sudo)."
    fi
}

# Vuelve a ejecutar el script actual con sudo manteniendo los parámetros (excepto --elevar / --pausa) y agrega --pausa.
start_summit_como_admin() {
    local script="$1"
    shift
    local args=()
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --elevar|--pausa) ;;
            *) args+=("$1") ;;
        esac
        shift
    done
    args+=("--pausa")
    exec sudo -- "$script" "${args[@]}"
}

# ---------------------------------------------------------------------------------------------------------------
# Configuración (/opt/summit/config/summit.conf)
# ---------------------------------------------------------------------------------------------------------------

init_summit_config_base() {
    local raiz="${1:-/opt/summit}"
    raiz="${raiz%/}"
    [[ -z "$raiz" ]] && raiz='/'

    CFG_RAIZ="$raiz"
    CFG_MYSQL_BIN='/usr/bin'
    CFG_MYSQL_SERVIDOR='127.0.0.1'
    CFG_MYSQL_PUERTO=3306
    CFG_MYSQL_SERVICIO='mysql'
    CFG_BASE='summit_fitness_db'
    CFG_CARPETA_UPLOADS="$raiz/datos/uploads"
    CFG_CARPETA_COPIAS="$raiz/copias"
    CFG_DIAS_RETENCION=30
    CFG_COPIAS_MINIMAS=7
    CFG_DESTINO_EXTERNO=''
    CFG_DIAS_RETENCION_EXTERNO=30
    CFG_SIETE_ZIP='7z'
    CFG_ARCHIVO_SECRETOS="$raiz/config/secretos-copias.dat"
    CFG_CARPETA_REGISTROS="$raiz/logs"
    CFG_CARPETA_RESTAURACIONES="$raiz/restauraciones"
    CFG_HORAS_AVISO_COPIA=30
    CFG_ESPACIO_MINIMO_GB=5
    CFG_SERVICIO_BACKEND='summit-backend'
    CFG_SERVICIO_WEB='summit-web'
    CFG_URL_BACKEND='http://127.0.0.1:8080'
    CFG_URL_WEB='https://localhost'
    CFG_TAREA_COPIA='summit-copia'
    CFG_CARPETA_FACIAL="$raiz/facial"
    CFG_TAREA_CAMARA='summit-camara'
    CFG_URL_OLLAMA='http://127.0.0.1:11434'
    CFG_MODELO_IA='qwen3-vl:2b-instruct'
    CFG_MODELO_IA_TEXTO='qwen2.5:1.5b'
    CFG_RUTA_CONFIG=''
}

get_summit_ruta_config() {
    local ruta="${1:-}"
    if [[ -n "$ruta" ]]; then
        printf '%s\n' "$ruta"
        return 0
    fi
    if [[ -n "${SUMMIT_CONFIG:-}" ]]; then
        printf '%s\n' "$SUMMIT_CONFIG"
        return 0
    fi
    # Instalada: /opt/summit/scripts/comun.sh -> /opt/summit/config/summit.conf
    local junto
    junto="$(dirname "$SCRIPT_DIR")/config/summit.conf"
    if [[ -f "$junto" ]]; then
        printf '%s\n' "$junto"
        return 0
    fi
    printf '/opt/summit/config/summit.conf\n'
}

_summit_trim() {
    local s="$1"
    s="${s#"${s%%[![:space:]]*}"}"
    s="${s%"${s##*[![:space:]]}"}"
    printf '%s' "$s"
}

_summit_unquote() {
    local s="$1"
    if [[ "$s" =~ ^\'(.*)\'$ ]]; then
        printf '%s' "${BASH_REMATCH[1]}"
    elif [[ "$s" =~ ^\"(.*)\"$ ]]; then
        printf '%s' "${BASH_REMATCH[1]}"
    else
        printf '%s' "$s"
    fi
}

# Lee summit.conf sin ejecutar código (solo pares CLAVE=valor).
read_summit_config() {
    local ruta="${1:-}"
    local opcional="${2:-0}"
    ruta="$(get_summit_ruta_config "$ruta")"
    if [[ ! -f "$ruta" ]]; then
        if [[ "$opcional" == '1' ]]; then
            init_summit_config_base '/opt/summit'
            return 0
        fi
        summit_die "No encontré la configuración de SUMMIT ($ruta). Se crea con preparar-pc.sh."
    fi

    # Primera pasada: buscar RAIZ para derivar rutas por defecto
    local raiz='/opt/summit'
    local linea n=0 clave valor
    while IFS= read -r linea || [[ -n "$linea" ]]; do
        linea="${linea%$'\r'}"
        linea="$(_summit_trim "$linea")"
        [[ -z "$linea" || "$linea" == \#* ]] && continue
        if [[ "$linea" =~ ^([A-Za-z0-9_]+)[[:space:]]*=[[:space:]]*(.*)$ ]]; then
            clave="${BASH_REMATCH[1]}"
            valor="$(_summit_unquote "$(_summit_trim "${BASH_REMATCH[2]}")")"
            if [[ "$clave" == 'RAIZ' && -n "$valor" ]]; then
                raiz="$valor"
            fi
        fi
    done < "$ruta"

    init_summit_config_base "$raiz"

    # Segunda pasada: cargar todas las opciones y validar nombres
    while IFS= read -r linea || [[ -n "$linea" ]]; do
        n=$((n + 1))
        linea="${linea%$'\r'}"
        linea="$(_summit_trim "$linea")"
        [[ -z "$linea" || "$linea" == \#* ]] && continue
        if [[ ! "$linea" =~ ^([A-Za-z0-9_]+)[[:space:]]*=[[:space:]]*(.*)$ ]]; then
            summit_die "La configuración $ruta tiene un error en la línea $n: $linea"
        fi
        clave="${BASH_REMATCH[1]}"
        valor="$(_summit_unquote "$(_summit_trim "${BASH_REMATCH[2]}")")"
        case "$clave" in
            RAIZ)                   CFG_RAIZ="${valor%/}"; [[ -z "$CFG_RAIZ" ]] && CFG_RAIZ='/' ;;
            MYSQL_BIN)              CFG_MYSQL_BIN="$valor" ;;
            MYSQL_SERVIDOR)         CFG_MYSQL_SERVIDOR="$valor" ;;
            MYSQL_PUERTO)           CFG_MYSQL_PUERTO="$valor" ;;
            MYSQL_SERVICIO)         CFG_MYSQL_SERVICIO="$valor" ;;
            BASE)                   CFG_BASE="$valor" ;;
            CARPETA_UPLOADS)        CFG_CARPETA_UPLOADS="$valor" ;;
            CARPETA_COPIAS)         CFG_CARPETA_COPIAS="$valor" ;;
            DIAS_RETENCION)         CFG_DIAS_RETENCION="$valor" ;;
            COPIAS_MINIMAS)         CFG_COPIAS_MINIMAS="$valor" ;;
            DESTINO_EXTERNO)        CFG_DESTINO_EXTERNO="$valor" ;;
            DIAS_RETENCION_EXTERNO) CFG_DIAS_RETENCION_EXTERNO="$valor" ;;
            SIETE_ZIP)              CFG_SIETE_ZIP="$valor" ;;
            ARCHIVO_SECRETOS)       CFG_ARCHIVO_SECRETOS="$valor" ;;
            CARPETA_REGISTROS)      CFG_CARPETA_REGISTROS="$valor" ;;
            CARPETA_RESTAURACIONES) CFG_CARPETA_RESTAURACIONES="$valor" ;;
            HORAS_AVISO_COPIA)      CFG_HORAS_AVISO_COPIA="$valor" ;;
            ESPACIO_MINIMO_GB)      CFG_ESPACIO_MINIMO_GB="$valor" ;;
            SERVICIO_BACKEND)       CFG_SERVICIO_BACKEND="$valor" ;;
            SERVICIO_WEB)           CFG_SERVICIO_WEB="$valor" ;;
            URL_BACKEND)            CFG_URL_BACKEND="$valor" ;;
            URL_WEB)                CFG_URL_WEB="$valor" ;;
            TAREA_COPIA)            CFG_TAREA_COPIA="$valor" ;;
            CARPETA_FACIAL)         CFG_CARPETA_FACIAL="$valor" ;;
            TAREA_CAMARA)           CFG_TAREA_CAMARA="$valor" ;;
            URL_OLLAMA)             CFG_URL_OLLAMA="$valor" ;;
            MODELO_IA)              CFG_MODELO_IA="$valor" ;;
            MODELO_IA_TEXTO)        CFG_MODELO_IA_TEXTO="$valor" ;;
            *)
                summit_aviso "AVISO: La configuración tiene una opción que no conozco y no se usa: $clave"
                ;;
        esac
    done < "$ruta"

    for num_var in MYSQL_PUERTO DIAS_RETENCION COPIAS_MINIMAS DIAS_RETENCION_EXTERNO HORAS_AVISO_COPIA ESPACIO_MINIMO_GB; do
        local ref="CFG_$num_var"
        if [[ ! "${!ref}" =~ ^[0-9]+$ ]]; then
            summit_die "La opción $num_var en $ruta tiene que ser un número entero (tiene '${!ref}')."
        fi
    done

    CFG_RUTA_CONFIG="$ruta"
}

assert_summit_nombre_base() {
    local nombre="$1"
    if [[ ! "$nombre" =~ ^[A-Za-z0-9_]{1,64}$ ]]; then
        summit_die "Nombre de base de datos inválido: '$nombre' (solo letras sin acentos, números y _)."
    fi
    local minus="${nombre,,}"
    case "$minus" in
        mysql|sys|information_schema|performance_schema)
            summit_die "La base '$nombre' es del sistema de MySQL."
            ;;
    esac
}

# ---------------------------------------------------------------------------------------------------------------
# Permisos de archivos y carpetas
# ---------------------------------------------------------------------------------------------------------------

new_summit_carpeta_privada() {
    local ruta="$1"
    mkdir -p "$ruta"
    chmod 700 "$ruta"
}

# ---------------------------------------------------------------------------------------------------------------
# Secretos de las copias (secretos-copias.dat)
# Cifrados con OpenSSL AES-256-CBC + PBKDF2 usando una clave derivada de /etc/machine-id y SUMMIT_ENTROPIA,
# y guardados con permisos 0600 (solo root / propietario). Igual que DPAPI LocalMachine en Windows: si se copia a
# otra PC, el archivo no se puede descifrar; por eso la clave de cifrado tiene que estar anotada fuera de la PC.
# ---------------------------------------------------------------------------------------------------------------

_summit_machine_secret() {
    local mid=''
    if [[ -r /etc/machine-id ]]; then
        mid="$(tr -d '[:space:]' < /etc/machine-id)"
    elif [[ -r /var/lib/dbus/machine-id ]]; then
        mid="$(tr -d '[:space:]' < /var/lib/dbus/machine-id)"
    else
        mid="$(hostname -f 2>/dev/null || hostname)"
    fi
    printf '%s:%s' "$mid" "$SUMMIT_ENTROPIA"
}

# Lee secretos-copias.dat y exporta las claves en la variable asociativa global SUMMIT_SECRETOS (o imprime JSON).
declare -gA SUMMIT_SECRETOS=()

read_summit_secretos() {
    local ruta="$1"
    SUMMIT_SECRETOS=()
    if [[ ! -e "$ruta" ]]; then
        return 0
    fi
    if [[ ! -r "$ruta" ]]; then
        summit_die "No tengo permiso para leer $ruta. Ejecutá el comando con sudo."
    fi
    summit_require_cmd openssl "Instalalo con: sudo apt install openssl"
    summit_require_cmd python3 "Instalalo con: sudo apt install python3"

    local cabecera
    cabecera="$(head -n 1 "$ruta" | tr -d '\r[:space:]')"
    if [[ "$cabecera" != 'SUMMIT-SECRETOS-1' ]]; then
        summit_die "El archivo de secretos $ruta no tiene el formato esperado."
    fi

    local payload json clave
    payload="$(tail -n +2 "$ruta")"
    if [[ -z "$payload" ]]; then
        summit_die "El archivo de secretos $ruta está vacío."
    fi

    clave="$(_summit_machine_secret)"
    if ! json="$(printf '%s\n' "$payload" | openssl enc -d -aes-256-cbc -pbkdf2 -iter 100000 -base64 -pass fd:3 3<<<"$clave" 2>/dev/null)"; then
        summit_die "No pude descifrar $ruta: solo se puede leer en la PC donde se guardó. En otra PC, volvé a cargar las claves (guardar-clave-copias.sh y crear-usuarios-mysql.sh)."
    fi

    local k v
    while IFS=$'\t' read -r k v; do
        [[ -n "$k" ]] && SUMMIT_SECRETOS["$k"]="$v"
    done < <(python3 -c '
import json, sys
data = json.load(sys.stdin)
for k, v in data.items():
    print(f"{k}\t{v}")
' <<< "$json")
}

save_summit_secretos() {
    local ruta="$1"
    summit_require_cmd openssl "Instalalo con: sudo apt install openssl"
    summit_require_cmd python3 "Instalalo con: sudo apt install python3"

    local carpeta
    carpeta="$(dirname "$ruta")"
    if [[ ! -d "$carpeta" ]]; then
        new_summit_carpeta_privada "$carpeta"
    fi

    # Serializa SUMMIT_SECRETOS como JSON seguro usando argumentos por stdin
    local json clave cifrado temporal
    json="$(
        for k in "${!SUMMIT_SECRETOS[@]}"; do
            printf '%s\t%s\n' "$k" "${SUMMIT_SECRETOS[$k]}"
        done | python3 -c '
import json, sys
d = {}
for line in sys.stdin:
    line = line.rstrip("\n")
    if "\t" in line:
        k, v = line.split("\t", 1)
        d[k] = v
print(json.dumps(d, separators=(",", ":")))
'
    )"

    clave="$(_summit_machine_secret)"
    cifrado="$(printf '%s' "$json" | openssl enc -aes-256-cbc -pbkdf2 -iter 100000 -base64 -pass fd:3 3<<<"$clave")"

    temporal="$ruta.nuevo"
    umask 077
    : > "$temporal"
    chmod 600 "$temporal"
    {
        printf 'SUMMIT-SECRETOS-1\n'
        printf '%s\n' "$cifrado"
    } > "$temporal"
    mv -f "$temporal" "$ruta"
    chmod 600 "$ruta"
}

# Clave al azar fácil de anotar a mano: 6 grupos de 4 letras y números sin los que se confunden (0/O, 1/I/L).
new_summit_clave_anotable() {
    local grupos="${1:-6}"
    local alfabeto='ABCDEFGHJKMNPQRSTUVWXYZ23456789'
    python3 -c '
import secrets, sys
alf = sys.argv[1]
grupos = int(sys.argv[2])
print("-".join("".join(secrets.choice(alf) for _ in range(4)) for _ in range(grupos)))
' "$alfabeto" "$grupos"
}

# Clave al azar para cuentas que no escribe una persona (usuarios de MySQL): letras y números, sin signos raros.
new_summit_clave_interna() {
    local largo="${1:-32}"
    local alfabeto='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789'
    python3 -c '
import secrets, sys
alf = sys.argv[1]
largo = int(sys.argv[2])
print("".join(secrets.choice(alf) for _ in range(largo)))
' "$alfabeto" "$largo"
}

test_summit_clave_cifrado() {
    local clave="$1"
    if [[ -z "$clave" ]]; then
        printf 'está vacía\n'; return 0
    fi
    if [[ "${#clave}" -lt 16 ]]; then
        printf 'tiene que tener 16 caracteres o más\n'; return 0
    fi
    if [[ "$clave" =~ [^[:print:]] ]] || LC_ALL=C grep -q '[^ -~]' <<<"$clave"; then
        printf 'solo puede tener letras sin acentos, números, espacios y signos comunes (sin ñ ni acentos)\n'; return 0
    fi
    if [[ "$clave" != "$(_summit_trim "$clave")" ]]; then
        printf 'no puede empezar ni terminar con un espacio\n'; return 0
    fi
    return 1
}

# ---------------------------------------------------------------------------------------------------------------
# Registro (log)
# ---------------------------------------------------------------------------------------------------------------

start_summit_registro() {
    local carpeta="$1"
    local nombre="$2"
    mkdir -p "$carpeta"
    SUMMIT_ARCHIVO_REGISTRO="$carpeta/$nombre"
    if [[ -f "$SUMMIT_ARCHIVO_REGISTRO" ]]; then
        local tam
        tam="$(stat -c '%s' "$SUMMIT_ARCHIVO_REGISTRO" 2>/dev/null || echo 0)"
        if [[ "$tam" -gt 5242880 ]]; then
            mv -f "$SUMMIT_ARCHIVO_REGISTRO" "$SUMMIT_ARCHIVO_REGISTRO.anterior"
        fi
    fi
}

write_summit_registro() {
    local mensaje="$1"
    local nivel="${2:-INFO}"
    local ahora linea color
    ahora="$(date '+%Y-%m-%d %H:%M:%S')"
    linea="$ahora [$nivel] $mensaje"
    if [[ -n "$SUMMIT_ARCHIVO_REGISTRO" ]]; then
        printf '%s\n' "$linea" >> "$SUMMIT_ARCHIVO_REGISTRO" 2>/dev/null || true
    fi
    case "$nivel" in
        OK)    color="$_C_VERDE" ;;
        AVISO) color="$_C_AMARILLO" ;;
        ERROR) color="$_C_ROJO" ;;
        *)     color="$_C_GRIS" ;;
    esac
    printf '%s%s%s\n' "$color" "$linea" "$_C_RESET"
}

# ---------------------------------------------------------------------------------------------------------------
# Programas externos (mysql, mysqldump, 7-Zip)
# ---------------------------------------------------------------------------------------------------------------

get_summit_mysql_bin() {
    local nombre="$1"
    if [[ -n "${CFG_MYSQL_BIN:-}" && -x "$CFG_MYSQL_BIN/$nombre" ]]; then
        printf '%s\n' "$CFG_MYSQL_BIN/$nombre"
        return 0
    fi
    if command -v "$nombre" >/dev/null 2>&1; then
        command -v "$nombre"
        return 0
    fi
    return 1
}

# Archivo temporal con el usuario y la contraseña para mysql/mysqldump (así no van en la línea de comandos).
new_summit_opciones_mysql() {
    local carpeta="$1"
    local usuario="$2"
    local clave="$3"
    local servidor="${4:-127.0.0.1}"
    local puerto="${5:-3306}"

    local ruta u_esc c_esc
    ruta="$(mktemp "$carpeta/mysql-XXXXXX.cnf")"
    chmod 600 "$ruta"
    u_esc="${usuario//\\/\\\\}"; u_esc="${u_esc//\"/\\\"}"
    c_esc="${clave//\\/\\\\}";   c_esc="${c_esc//\"/\\\"}"
    cat > "$ruta" <<EOF
[client]
user="$u_esc"
password="$c_esc"
host=$servidor
port=$puerto
EOF
    chmod 600 "$ruta"
    printf '%s\n' "$ruta"
}

remove_summit_archivo() {
    local ruta="${1:-}"
    if [[ -n "$ruta" && -f "$ruta" ]]; then
        local tam
        tam="$(stat -c '%s' "$ruta" 2>/dev/null || echo 0)"
        if [[ "$tam" -gt 0 ]]; then
            dd if=/dev/zero of="$ruta" bs=1 count="$tam" conv=notrunc status=none 2>/dev/null || true
        fi
        rm -f "$ruta"
    fi
}

# invoke_summit_mysql <opciones> [sql] [base] [archivo_entrada] [sql_por_entrada] [timeout_seg]
invoke_summit_mysql() {
    local opciones="$1"
    local sql="${2:-}"
    local base="${3:-}"
    local archivo_entrada="${4:-}"
    local sql_por_entrada="${5:-}"
    local timeout_seg="${6:-0}"

    local mysql_bin
    mysql_bin="$(get_summit_mysql_bin mysql)" || summit_die "No encontré mysql en $CFG_MYSQL_BIN ni en el PATH."

    local args=("--defaults-file=$opciones" '--default-character-set=utf8mb4' '--batch' '--skip-column-names')
    [[ -n "$sql" ]] && args+=('--execute' "$sql")
    [[ -n "$base" ]] && args+=("$base")

    local salida='' codigo=0
    local runner=("$mysql_bin" "${args[@]}")
    if [[ "$timeout_seg" -gt 0 ]] && command -v timeout >/dev/null 2>&1; then
        runner=(timeout "$timeout_seg" "${runner[@]}")
    fi

    if [[ -n "$archivo_entrada" ]]; then
        salida="$("${runner[@]}" < "$archivo_entrada" 2>&1)" || codigo=$?
    elif [[ -n "$sql_por_entrada" ]]; then
        salida="$(printf '%s' "$sql_por_entrada" | "${runner[@]}" 2>&1)" || codigo=$?
    else
        salida="$("${runner[@]}" 2>&1)" || codigo=$?
    fi

    if [[ "$codigo" -eq 124 ]]; then
        summit_die "mysql no terminó en $timeout_seg segundos y se cortó."
    fi
    if [[ "$codigo" -ne 0 ]]; then
        summit_die "MySQL devolvió un error: $salida"
    fi
    printf '%s' "$salida"
}

get_summit_tablas() {
    local opciones="$1"
    local base="$2"
    assert_summit_nombre_base "$base"
    local sql="SELECT table_name FROM information_schema.tables WHERE table_schema = '$base' AND table_type = 'BASE TABLE' ORDER BY table_name"
    invoke_summit_mysql "$opciones" "$sql"
}

test_summit_base_existe() {
    local opciones="$1"
    local base="$2"
    assert_summit_nombre_base "$base"
    local sql="SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name = '$base'"
    local cnt
    cnt="$(invoke_summit_mysql "$opciones" "$sql" | head -n 1 | tr -d '[:space:]')"
    [[ "$cnt" == '1' ]]
}

# Imprime líneas "tabla<TAB>conteo"
get_summit_conteos() {
    local opciones="$1"
    local base="$2"
    shift 2
    local tablas=("$@")
    [[ "${#tablas[@]}" -eq 0 ]] && return 0

    local partes=() tabla t_esc b_esc
    b_esc="${base//\`/\`\`}"
    for tabla in "${tablas[@]}"; do
        [[ -z "$tabla" ]] && continue
        t_esc="${tabla//\'/\'\'}"
        local t_id="${tabla//\`/\`\`}"
        partes+=("SELECT '$t_esc', COUNT(*) FROM \`$b_esc\`.\`$t_id\`")
    done
    [[ "${#partes[@]}" -eq 0 ]] && return 0

    local sql='' i
    for ((i = 0; i < ${#partes[@]}; i++)); do
        [[ "$i" -gt 0 ]] && sql+=' UNION ALL '
        sql+="${partes[$i]}"
    done
    invoke_summit_mysql "$opciones" "$sql"
}

# Imprime líneas "tabla<TAB>checksum"
get_summit_checksums() {
    local opciones="$1"
    local base="$2"
    shift 2
    local tablas=("$@")
    [[ "${#tablas[@]}" -eq 0 ]] && return 0

    local lista='' tabla b_esc t_id
    b_esc="${base//\`/\`\`}"
    for tabla in "${tablas[@]}"; do
        [[ -z "$tabla" ]] && continue
        t_id="${tabla//\`/\`\`}"
        [[ -n "$lista" ]] && lista+=', '
        lista+="\`$b_esc\`.\`$t_id\`"
    done
    [[ -z "$lista" ]] && return 0

    local linea col1 col2
    while IFS=$'\t' read -r col1 col2; do
        [[ -z "$col1" ]] && continue
        col1="${col1#"$base."}"
        printf '%s\t%s\n' "$col1" "$col2"
    done < <(invoke_summit_mysql "$opciones" "CHECKSUM TABLE $lista")
}

# ---------------------------------------------------------------------------------------------------------------
# 7-Zip
# ---------------------------------------------------------------------------------------------------------------

get_summit_7zip() {
    local candidatos=()
    [[ -n "${CFG_SIETE_ZIP:-}" ]] && candidatos+=("$CFG_SIETE_ZIP")
    candidatos+=('7z' '7zz' '7za' '/usr/bin/7z' '/usr/bin/7zz' '/usr/bin/7za')
    local c
    for c in "${candidatos[@]}"; do
        if [[ "$c" == */* ]]; then
            [[ -x "$c" ]] && { printf '%s\n' "$c"; return 0; }
        elif command -v "$c" >/dev/null 2>&1; then
            command -v "$c"
            return 0
        fi
    done
    summit_die "No encontré 7-Zip (7z). Instalalo con: sudo apt install 7zip  (o p7zip-full)"
}

# Ejecuta 7-Zip pasándole la clave por entrada estándar (nunca en la línea de comandos).
# Uso: invoke_summit_7zip <bin> <clave> <directorio_o_vacio> <cmd> [args...]
# Guarda salida en SUMMIT_7Z_SALIDA y código en SUMMIT_7Z_CODIGO.
SUMMIT_7Z_SALIDA=''
SUMMIT_7Z_CODIGO=0

invoke_summit_7zip() {
    local siete_zip="$1"
    local clave="$2"
    local directorio="$3"
    local cmd="$4"
    shift 4

    local args=("$cmd" '-sccUTF-8' '-bd' '-y' "$@")
    SUMMIT_7Z_SALIDA=''
    SUMMIT_7Z_CODIGO=0
    if [[ -n "$directorio" ]]; then
        SUMMIT_7Z_SALIDA="$(cd "$directorio" && printf '%s\n' "$clave" | "$siete_zip" "${args[@]}" 2>&1)" || SUMMIT_7Z_CODIGO=$?
    else
        SUMMIT_7Z_SALIDA="$(printf '%s\n' "$clave" | "$siete_zip" "${args[@]}" 2>&1)" || SUMMIT_7Z_CODIGO=$?
    fi
    return "$SUMMIT_7Z_CODIGO"
}

get_summit_mensaje_7zip() {
    local texto="$1"
    local codigo="$2"
    if grep -qi 'Wrong password' <<<"$texto"; then
        printf 'la clave de cifrado no es la correcta\n'
        return 0
    fi
    local lineas
    lineas="$(grep -E 'ERROR|WARNING|Cannot|Can not|No files' <<<"$texto" | head -n 5 | paste -sd '|' - | sed 's/|/ | /g' || true)"
    if [[ -n "$lineas" ]]; then
        printf '%s\n' "$lineas"
    else
        printf '7-Zip terminó con el código %s\n' "$codigo"
    fi
}

# ---------------------------------------------------------------------------------------------------------------
# Varios
# ---------------------------------------------------------------------------------------------------------------

format_summit_tamano() {
    local bytes="$1"
    awk -v b="$bytes" 'BEGIN {
        if (b >= 1073741824) printf "%.1f GB", b / 1073741824;
        else if (b >= 1048576) printf "%.1f MB", b / 1048576;
        else if (b >= 1024) printf "%.0f KB", b / 1024;
        else printf "%.0f bytes", b;
    }'
}

get_summit_espacio_libre() {
    local ruta="$1"
    while [[ -n "$ruta" && ! -e "$ruta" && "$ruta" != '/' ]]; do
        ruta="$(dirname "$ruta")"
    done
    [[ -e "$ruta" ]] || return 1
    df -PB1 "$ruta" 2>/dev/null | awk 'NR==2 {print $4}'
}

get_summit_espacio_total() {
    local ruta="$1"
    while [[ -n "$ruta" && ! -e "$ruta" && "$ruta" != '/' ]]; do
        ruta="$(dirname "$ruta")"
    done
    [[ -e "$ruta" ]] || return 1
    df -PB1 "$ruta" 2>/dev/null | awk 'NR==2 {print $2}'
}

# Extrae fecha de "summit-copia-AAAA-MM-DD_HHMM[SS][-etiqueta].7z" como epoch unix (imprime nada si no coincide).
get_summit_fecha_copia_epoch() {
    local nombre="$1"
    if [[ "$nombre" =~ ^summit-copia-([0-9]{4})-([0-9]{2})-([0-9]{2})_([0-9]{2})([0-9]{2})([0-9]{2})?(-[a-z0-9-]+)?\.7z$ ]]; then
        local seg="${BASH_REMATCH[6]:-00}"
        date -d "${BASH_REMATCH[1]}-${BASH_REMATCH[2]}-${BASH_REMATCH[3]} ${BASH_REMATCH[4]}:${BASH_REMATCH[5]}:${seg}" '+%s' 2>/dev/null || true
    fi
}

# Lista "epoch<TAB>ruta" de las copias válidas en una carpeta, ordenadas de más nueva a más vieja.
get_summit_copias() {
    local carpeta="$1"
    [[ -d "$carpeta" ]] || return 0
    local archivo nombre epoch
    local lista=()
    while IFS= read -r -d '' archivo; do
        nombre="$(basename "$archivo")"
        epoch="$(get_summit_fecha_copia_epoch "$nombre")"
        [[ -n "$epoch" ]] && lista+=("${epoch}"$'\t'"${archivo}")
    done < <(find "$carpeta" -maxdepth 1 -type f -name 'summit-copia-*.7z' -print0 2>/dev/null)
    if [[ "${#lista[@]}" -gt 0 ]]; then
        printf '%s\n' "${lista[@]}" | sort -t$'\t' -k1,1nr
    fi
}

get_summit_hash() {
    sha256sum "$1" | awk '{print tolower($1)}'
}

test_summit_volcado_completo() {
    local ruta="$1"
    [[ -s "$ruta" ]] || return 1
    tail -c 400 "$ruta" | grep -q -- '-- Dump completed'
}

# ---------------------------------------------------------------------------------------------------------------
# Configuración privada del backend (app/config/application.properties)
# ---------------------------------------------------------------------------------------------------------------

get_summit_propiedad() {
    local ruta="$1"
    local nombre="$2"
    [[ -f "$ruta" ]] || return 0
    python3 -c '
import re, sys
ruta, nombre = sys.argv[1], sys.argv[2]
pat = re.compile(r"^\s*" + re.escape(nombre) + r"\s*[=:]\s*(.*)$")
with open(ruta, "r", encoding="utf-8", errors="replace") as f:
    for line in f:
        m = pat.match(line.rstrip("\r\n"))
        if m:
            print(m.group(1).strip())
            break
' "$ruta" "$nombre"
}

set_summit_propiedad() {
    local ruta="$1"
    local nombre="$2"
    local valor="$3"
    python3 -c '
import os, re, sys
ruta, nombre, valor = sys.argv[1], sys.argv[2], sys.argv[3]
pat = re.compile(r"^\s*" + re.escape(nombre) + r"\s*[=:]")
lines = []
if os.path.exists(ruta):
    with open(ruta, "r", encoding="utf-8", errors="replace") as f:
        lines = [l.rstrip("\r\n") for l in f]
changed = False
for i, l in enumerate(lines):
    if pat.match(l):
        lines[i] = f"{nombre}={valor}"
        changed = True
        break
if not changed:
    lines.append(f"{nombre}={valor}")
with open(ruta, "w", encoding="utf-8", newline="\n") as f:
    f.write("\n".join(lines) + "\n")
' "$ruta" "$nombre" "$valor"
}

# Crea application.properties desde la plantilla si no existe, con JWT_SECRET y ADMIN_PASSWORD al azar.
# Imprime la contraseña inicial del admin si la acaba de generar.
initialize_summit_config_app() {
    local ruta="$1"
    local raiz="$2"
    local carpeta
    carpeta="$(dirname "$ruta")"
    if [[ ! -d "$carpeta" ]]; then
        new_summit_carpeta_privada "$carpeta"
    fi
    if [[ ! -f "$ruta" ]]; then
        local plantilla="$SCRIPT_DIR/plantillas/application.properties"
        [[ -f "$plantilla" ]] || summit_die "No encontré la plantilla $plantilla."
        umask 077
        : > "$ruta"
        chmod 600 "$ruta"
        python3 -c '
import sys
plantilla, dst, raiz = sys.argv[1], sys.argv[2], sys.argv[3].rstrip("/") or "/"
with open(plantilla, "r", encoding="utf-8") as f:
    txt = f.read()
txt = txt.replace("/opt/summit", raiz)
with open(dst, "w", encoding="utf-8", newline="\n") as f:
    f.write(txt)
' "$plantilla" "$ruta" "$raiz"
    fi
    if [[ -z "$(get_summit_propiedad "$ruta" 'JWT_SECRET')" ]]; then
        local jwt
        jwt="$(python3 -c 'import base64, os; print(base64.b64encode(os.urandom(64)).decode())')"
        set_summit_propiedad "$ruta" 'JWT_SECRET' "$jwt"
    fi
    if [[ -z "$(get_summit_propiedad "$ruta" 'ADMIN_PASSWORD')" ]]; then
        local admin_nueva
        admin_nueva="$(new_summit_clave_interna 12)"
        set_summit_propiedad "$ruta" 'ADMIN_PASSWORD' "$admin_nueva"
        printf '%s\n' "$admin_nueva"
    fi
}

get_summit_ruta_config_app() {
    printf '%s/app/config/application.properties\n' "$CFG_RAIZ"
}

# Genera FACIAL_TOKEN y FACIAL_CLAVE si faltan. Imprime "NUEVA=1|0\tTOKEN=..."
initialize_summit_claves_faciales() {
    local ruta_app="$1"
    [[ -f "$ruta_app" ]] || summit_die "No existe $ruta_app: primero corré preparar-pc.sh."
    local nuevas=0 nombre val
    for nombre in FACIAL_TOKEN FACIAL_CLAVE; do
        if [[ -z "$(get_summit_propiedad "$ruta_app" "$nombre")" ]]; then
            val="$(python3 -c 'import base64, os; print(base64.b64encode(os.urandom(32)).decode())')"
            set_summit_propiedad "$ruta_app" "$nombre" "$val"
            nuevas=1
        fi
    done
    val="$(get_summit_propiedad "$ruta_app" 'FACIAL_TOKEN')"
    printf '%s\t%s\n' "$nuevas" "$val"
}

# ---------------------------------------------------------------------------------------------------------------
# Programas de la PC (Java) y versiones de SUMMIT
# ---------------------------------------------------------------------------------------------------------------

get_summit_java() {
    local ruta="${1:-}"
    local candidatos=()
    [[ -n "$ruta" ]] && candidatos+=("$ruta")
    [[ -n "${JAVA_HOME:-}" ]] && candidatos+=("$JAVA_HOME/bin/java")
    if command -v java >/dev/null 2>&1; then
        candidatos+=("$(command -v java)")
    fi
    local c ver
    for c in "${candidatos[@]}"; do
        [[ -x "$c" ]] || continue
        ver="$("$c" -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p' | head -n 1 || true)"
        if [[ -n "$ver" && "$ver" -ge 21 ]]; then
            readlink -f "$c"
            return 0
        fi
    done
    summit_die 'No encontré Java 21 o más nuevo. Instalalo con: sudo apt install openjdk-21-jdk  (o dnf install java-21-openjdk-devel).'
}

# Copia el frontend compilado a destino manteniendo archivos de assets/ más nuevos que DiasAssetsViejos días.
copy_summit_web() {
    local origen="$1"
    local destino="$2"
    local dias="${3:-30}"
    origen="$(readlink -f "$origen")"
    [[ -f "$origen/index.html" ]] || summit_die "No hay un frontend compilado en $origen."
    mkdir -p "$destino"
    destino="$(readlink -f "$destino")"
    cp -a "$origen/." "$destino/"

    # Borra archivos obsoletos en destino que no existen en origen (excepto assets/ recientes)
    local rel archivo mtime limite
    limite=$(( $(date +%s) - dias * 86400 ))
    while IFS= read -r -d '' archivo; do
        rel="${archivo#"$destino"/}"
        if [[ -e "$origen/$rel" ]]; then
            continue
        fi
        if [[ "$rel" == assets/* ]]; then
            mtime="$(stat -c '%Y' "$archivo" 2>/dev/null || echo 0)"
            if [[ "$mtime" -gt "$limite" ]]; then
                continue
            fi
        fi
        rm -f "$archivo"
    done < <(find "$destino" -type f -print0)
}

# ---------------------------------------------------------------------------------------------------------------
# Ajustes de versiones nuevas en una instalación que ya existe
# ---------------------------------------------------------------------------------------------------------------

# Ajusta el texto de un Caddyfile y devuelve por stdout las descripciones de cambios realizados (una por línea);
# escribe el nuevo texto en la ruta dada como segundo argumento si es distinto de '-'.
update_summit_caddyfile_texto() {
    local ruta_origen="$1"
    local ruta_destino="$2"
    python3 -c '
import re, sys
src, dst = sys.argv[1], sys.argv[2]
with open(src, "r", encoding="utf-8") as f:
    texto = f.read()
cambios = []
salto = "\r\n" if "\r\n" in texto else "\n"

if re.search(r"Content-Security-Policy-Report-Only(\s+\")", texto):
    texto = re.sub(r"Content-Security-Policy-Report-Only(\s+\")", r"Content-Security-Policy\1", texto)
    cambios.append("la política de seguridad de contenido (CSP) bloquea, ya no solo informa")

if re.search(r"connect-src \x27self\x27(?! data:)", texto):
    texto = re.sub(r"connect-src \x27self\x27(?! data:)", "connect-src \x27self\x27 data:", texto)
    cambios.append("la CSP permite data: en connect-src (lo usan los PDF)")

if "/api/facial/dispositivo/" not in texto:
    m = re.search(r"(?m)^(?P<sangria>[ \t]*)handle /api/\* \{", texto)
    if not m:
        print("ERROR:No encontré \"handle /api/* {\" en el Caddyfile: agregá a mano el bloqueo de /api/facial/dispositivo/*.", file=sys.stderr)
        sys.exit(2)
    s = m.group("sangria")
    bloque = (
        f"{s}# Las rutas del servicio de la cámara no se publican en la red: la cámara le habla directo al backend{salto}"
        f"{s}handle /api/facial/dispositivo/* {{{salto}{s}\trespond 404{salto}{s}}}{salto}{salto}"
    )
    texto = texto[:m.start()] + bloque + texto[m.start():]
    cambios.append("las rutas del servicio de la cámara (/api/facial/dispositivo/*) ya no se publican en la red")

if dst != "-" and cambios:
    with open(dst, "w", encoding="utf-8", newline="") as f:
        f.write(texto)
for c in cambios:
    print(c)
' "$ruta_origen" "$ruta_destino"
}

get_summit_caddy_bin() {
    if [[ -x "$CFG_RAIZ/caddy/caddy" ]]; then
        printf '%s\n' "$CFG_RAIZ/caddy/caddy"
        return 0
    fi
    if command -v caddy >/dev/null 2>&1; then
        command -v caddy
        return 0
    fi
    return 1
}

update_summit_caddyfile() {
    local caddyfile="$CFG_RAIZ/caddy/Caddyfile"
    if [[ ! -f "$caddyfile" ]]; then
        write_summit_registro "No hay $caddyfile: no se ajustó." 'AVISO'
        return 0
    fi
    local tmp_nuevo cambios err_out='' rc=0
    tmp_nuevo="$(mktemp)"
    cp -f "$caddyfile" "$tmp_nuevo"
    cambios="$(update_summit_caddyfile_texto "$caddyfile" "$tmp_nuevo" 2>&1)" || rc=$?
    if [[ "$rc" -ne 0 ]]; then
        rm -f "$tmp_nuevo"
        write_summit_registro "${cambios#ERROR:}" 'AVISO'
        return 0
    fi
    if [[ -z "$cambios" ]]; then
        rm -f "$tmp_nuevo"
        write_summit_registro 'El Caddyfile ya tiene los ajustes de seguridad de esta versión.'
        return 0
    fi

    local copia
    copia="$caddyfile.antes-$(date '+%Y-%m-%d_%H%M%S')"
    cp -p "$caddyfile" "$copia"
    cp -f "$tmp_nuevo" "$caddyfile"
    rm -f "$tmp_nuevo"

    _revertir_caddy() {
        local motivo="$1"
        cp -f "$copia" "$caddyfile"
        if systemctl list-unit-files "$CFG_SERVICIO_WEB.service" >/dev/null 2>&1; then
            systemctl restart "$CFG_SERVICIO_WEB" >/dev/null 2>&1 || true
        fi
        write_summit_registro "No se aplicaron los ajustes del Caddyfile ($motivo): quedó el anterior. Revisalo a mano." 'AVISO'
    }

    local caddy_bin=''
    if caddy_bin="$(get_summit_caddy_bin)"; then
        local val_out
        if ! val_out="$("$caddy_bin" validate --config "$caddyfile" --adapter caddyfile 2>&1)"; then
            _revertir_caddy "caddy validate: $(tail -n 1 <<<"$val_out")"
            return 0
        fi
    fi

    if systemctl is-active --quiet "$CFG_SERVICIO_WEB" 2>/dev/null || systemctl list-unit-files "$CFG_SERVICIO_WEB.service" 2>/dev/null | grep -q "$CFG_SERVICIO_WEB"; then
        systemctl restart "$CFG_SERVICIO_WEB"
        local i responde=0
        for ((i = 0; i < 15; i++)); do
            sleep 2
            get_summit_respuesta_http "${CFG_URL_WEB%/}/" 5
            if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 && "$SUMMIT_HTTP_ESTADO" == '200' ]]; then
                responde=1
                break
            fi
        done
        if [[ "$responde" -eq 0 ]]; then
            _revertir_caddy "la app no respondió en $CFG_URL_WEB después de reiniciar $CFG_SERVICIO_WEB"
            return 0
        fi
    fi

    while IFS= read -r linea; do
        [[ -n "$linea" ]] && write_summit_registro "Caddyfile: $linea." 'OK'
    done <<< "$cambios"
    write_summit_registro "La versión anterior del Caddyfile quedó en $copia."
}

set_summit_esquema_validado() {
    local esperar_fn="$1"
    local app
    app="$(get_summit_ruta_config_app)"
    [[ -f "$app" ]] || return 0
    local actual
    actual="$(get_summit_propiedad "$app" 'spring.jpa.hibernate.ddl-auto')"
    [[ "$actual" == 'validate' ]] && return 0

    write_summit_registro 'Esquema de la base: pasa a "validate" (solo lo cambian las migraciones de Flyway)...'
    set_summit_propiedad "$app" 'spring.jpa.hibernate.ddl-auto' 'validate'
    systemctl restart "$CFG_SERVICIO_BACKEND"
    if "$esperar_fn"; then
        write_summit_registro 'El backend arrancó con el esquema validado.' 'OK'
        return 0
    fi
    set_summit_propiedad "$app" 'spring.jpa.hibernate.ddl-auto' 'update'
    systemctl restart "$CFG_SERVICIO_BACKEND"
    "$esperar_fn" || true
    write_summit_registro "Con \"validate\" el backend no arrancó: la base no coincide con el programa. Quedó en \"update\" (como antes) y SUMMIT funciona. El motivo está en $CFG_CARPETA_REGISTROS/summit-backend.log (buscá \"Schema validation\")." 'AVISO'
}

# ---------------------------------------------------------------------------------------------------------------
# Red y HTTP
# ---------------------------------------------------------------------------------------------------------------

get_summit_ips() {
    if command -v ip >/dev/null 2>&1; then
        ip -4 -o addr show scope global 2>/dev/null | awk '{print $4}' | cut -d/ -f1 | grep -vE '^(127\.|169\.254\.)' || true
    else
        hostname -I 2>/dev/null | tr ' ' '\n' | grep -E '^[0-9]+\.' | grep -vE '^(127\.|169\.254\.)' || true
    fi
}

SUMMIT_HTTP_RESPONDE=0
SUMMIT_HTTP_ESTADO=''
SUMMIT_HTTP_CONTENIDO=''
SUMMIT_HTTP_ERROR=''

get_summit_respuesta_http() {
    local url="$1"
    local seg="${2:-5}"
    SUMMIT_HTTP_RESPONDE=0
    SUMMIT_HTTP_ESTADO=''
    SUMMIT_HTTP_CONTENIDO=''
    SUMMIT_HTTP_ERROR=''

    if ! command -v curl >/dev/null 2>&1; then
        SUMMIT_HTTP_ERROR='curl no está instalado'
        return 0
    fi

    local tmp_body err_file rc=0 status=''
    tmp_body="$(mktemp)"
    err_file="$(mktemp)"
    status="$(curl -sS --max-time "$seg" -o "$tmp_body" -w '%{http_code}' "$url" 2>"$err_file")" || rc=$?

    if [[ "$rc" -eq 0 || ( -n "$status" && "$status" != '000' ) ]]; then
        SUMMIT_HTTP_RESPONDE=1
        SUMMIT_HTTP_ESTADO="$status"
        SUMMIT_HTTP_CONTENIDO="$(cat "$tmp_body" 2>/dev/null || true)"
    else
        SUMMIT_HTTP_ERROR="$(cat "$err_file" 2>/dev/null || printf 'error de conexión (código %s)' "$rc")"
    fi
    rm -f "$tmp_body" "$err_file"
}
