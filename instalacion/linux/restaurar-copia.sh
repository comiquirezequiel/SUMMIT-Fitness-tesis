#!/usr/bin/env bash
# Restaura una copia de seguridad de SUMMIT. Por defecto es una PRUEBA: no toca la base ni los archivos en uso.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: restaurar-copia.sh [opciones]

Modo prueba (el normal, para el simulacro mensual):
  descifra la copia, la restaura en una base NUEVA (summit_restauracion_AAAAMMDD_HHMMSS),
  verifica tabla por tabla (filas y checksums) y cuenta los archivos subidos.

Modo real (--reemplazar-base-real):
  pide escribir REEMPLAZAR, detiene el backend, hace una copia previa de resguardo,
  restaura y verifica en una base temporal antes de reemplazar la base real,
  repone uploads y FACIAL_CLAVE, y vuelve a arrancar el backend.

Opciones:
  --archivo RUTA            Archivo .7z de la copia
  --base-destino NOMBRE     Modo prueba: nombre de la base (summit_restauracion_...)
  --reemplazar-base-real    Reemplaza la base y archivos reales de SUMMIT
  --confirmacion TEXTO      Debe ser REEMPLAZAR para modo no interactivo
  --borrar-al-terminar      Modo prueba: borra la base y archivos de prueba al finalizar
  --borrar-prueba NOMBRE    Borra una base de prueba anterior y sus archivos, y termina
  --pedir-clave             Pide la clave de cifrado aunque exista en secretos-copias.dat
  --sin-copia-previa        Modo real: no hace copia de resguardo de la base actual
  --usuario-mysql NOMBRE    Administrador de MySQL (si no se da, se pregunta)
  --clave-mysql CLAVE       Contraseña del administrador de MySQL
  --config RUTA             Archivo summit.conf
  --elevar                  Pide sudo si no sos root y espera Enter al terminar
  --pausa                   Espera Enter al terminar
  -h, --help                Muestra esta ayuda
EOF
}

ARCHIVO=''
BASE_DESTINO=''
REEMPLAZAR_BASE_REAL=0
CONFIRMACION=''
BORRAR_AL_TERMINAR=0
BORRAR_PRUEBA=''
PEDIR_CLAVE=0
SIN_COPIA_PREVIA=0
USUARIO_MYSQL=''
CLAVE_MYSQL=''
TIENE_CLAVE_MYSQL=0
CONFIG=''
ELEVAR=0
PAUSA=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --archivo)              ARCHIVO="${2:-}"; shift 2 ;;
        --base-destino)         BASE_DESTINO="${2:-}"; shift 2 ;;
        --reemplazar-base-real) REEMPLAZAR_BASE_REAL=1; shift ;;
        --confirmacion)         CONFIRMACION="${2:-}"; shift 2 ;;
        --borrar-al-terminar)   BORRAR_AL_TERMINAR=1; shift ;;
        --borrar-prueba)        BORRAR_PRUEBA="${2:-}"; shift 2 ;;
        --pedir-clave)          PEDIR_CLAVE=1; shift ;;
        --sin-copia-previa)     SIN_COPIA_PREVIA=1; shift ;;
        --usuario-mysql)        USUARIO_MYSQL="${2:-}"; shift 2 ;;
        --clave-mysql)          CLAVE_MYSQL="${2:-}"; TIENE_CLAVE_MYSQL=1; shift 2 ;;
        --config)               CONFIG="${2:-}"; shift 2 ;;
        --elevar)               ELEVAR=1; shift ;;
        --pausa)                PAUSA=1; shift ;;
        -h|--help)              uso; exit 0 ;;
        *)                      summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

[[ -z "$BASE_DESTINO" || "$BASE_DESTINO" =~ ^summit_restauracion_[A-Za-z0-9_]{1,40}$ ]] || summit_die "Nombre de --base-destino inválido: '$BASE_DESTINO'."
[[ -z "$BORRAR_PRUEBA" || "$BORRAR_PRUEBA" =~ ^summit_restauracion_[A-Za-z0-9_]{1,40}$ ]] || summit_die "Nombre de --borrar-prueba inválido: '$BORRAR_PRUEBA'."

if [[ "$ELEVAR" -eq 1 ]] && ! test_summit_admin; then
    start_summit_como_admin "$0" "$@"
fi

CODIGO=1
TRABAJO=''
OPCIONES=''
SERVICIO_DETENIDO=''
BASE_CREADA=''

finalizar() {
    set +e
    if [[ -n "$BASE_CREADA" && -n "$OPCIONES" && "$REEMPLAZAR_BASE_REAL" -eq 0 ]]; then
        invoke_summit_mysql "$OPCIONES" "DROP DATABASE IF EXISTS \`${BASE_CREADA//\`/\`\`}\`" >/dev/null 2>&1 || true
    fi
    remove_summit_archivo "$OPCIONES"
    if [[ -n "$TRABAJO" && -d "$TRABAJO" ]] && [[ "$REEMPLAZAR_BASE_REAL" -eq 1 || -n "$BORRAR_PRUEBA" || "$CODIGO" -ne 0 ]]; then
        rm -rf "$TRABAJO"
    fi
    if [[ -n "$SERVICIO_DETENIDO" ]]; then
        if systemctl start "${SERVICIO_DETENIDO}.service" 2>/dev/null; then
            write_summit_registro "Servicio $SERVICIO_DETENIDO arrancado de nuevo."
        else
            write_summit_registro "No se pudo arrancar $SERVICIO_DETENIDO: arrancalo a mano (sudo systemctl start $SERVICIO_DETENIDO)." 'ERROR'
        fi
    fi
    if [[ "$PAUSA" -eq 1 ]]; then
        read -r -p 'Apretá Enter para cerrar' _ || true
    fi
    exit "$CODIGO"
}
trap finalizar EXIT

pedir_credencial_mysql() {
    if [[ -z "$USUARIO_MYSQL" ]]; then
        printf '\n'
        printf 'Hace falta un administrador de MySQL (el usuario root que elegiste al instalarlo). No se guarda.\n'
        read -r -p 'Usuario administrador de MySQL [root]: ' USUARIO_MYSQL
        [[ -z "$USUARIO_MYSQL" ]] && USUARIO_MYSQL='root'
    fi
    if [[ "$TIENE_CLAVE_MYSQL" -eq 0 ]]; then
        read -r -s -p "Contraseña de $USUARIO_MYSQL: " CLAVE_MYSQL
        printf '\n'
        TIENE_CLAVE_MYSQL=1
    fi
}

select_summit_copia() {
    local copias=() epoch ruta
    while IFS=$'\t' read -r epoch ruta; do
        [[ -n "$ruta" ]] && copias+=("$ruta")
    done < <(get_summit_copias "$CFG_CARPETA_COPIAS")

    [[ "${#copias[@]}" -gt 0 ]] || summit_die "No hay copias en $CFG_CARPETA_COPIAS. Indicá cuál con --archivo."

    if [[ -t 0 ]]; then
        printf '\nCopias disponibles en %s:\n' "$CFG_CARPETA_COPIAS" >&2
        local i
        for ((i = 0; i < ${#copias[@]} && i < 15; i++)); do
            printf '  [%d] %s (%s)\n' "$((i + 1))" "$(basename "${copias[$i]}")" "$(format_summit_tamano "$(stat -c '%s' "${copias[$i]}")")" >&2
        done
        local sel=''
        read -r -p 'Elegí el número [1]: ' sel
        [[ -z "$sel" ]] && sel=1
        [[ "$sel" =~ ^[0-9]+$ && "$sel" -ge 1 && "$sel" -le "${#copias[@]}" ]] || summit_die 'Selección inválida.'
        printf '%s\n' "${copias[$((sel - 1))]}"
    else
        write_summit_registro "Se usa la copia más nueva: ${copias[0]}"
        printf '%s\n' "${copias[0]}"
    fi
}

import_summit_volcado() {
    local opciones="$1"
    local base="$2"
    local sql="$3"
    local juego="$4"
    local intercalacion="$5"

    [[ "$juego" =~ ^[a-z0-9_]+$ ]] || juego='utf8mb4'
    [[ "$intercalacion" =~ ^[a-z0-9_]+$ ]] || intercalacion='utf8mb4_0900_ai_ci'
    local b_esc="${base//\`/\`\`}"
    invoke_summit_mysql "$opciones" "CREATE DATABASE \`$b_esc\` CHARACTER SET $juego COLLATE $intercalacion" >/dev/null
    write_summit_registro "Cargando el volcado en la base $base..."
    invoke_summit_mysql "$opciones" '' "$base" "$sql" '' 7200 >/dev/null
}

# Compara la base restaurada contra manifiesto.json. Imprime "PROBLEMAS<TAB>AVISOS<TAB>DETALLE".
test_contra_manifiesto() {
    local opciones="$1"
    local base="$2"
    local manifiesto_json="$3"
    local version_mysql="$4"

    local tablas=()
    mapfile -t tablas < <(get_summit_tablas "$opciones" "$base")
    local conteos_tsv huellas_tsv
    conteos_tsv="$(mktemp)"
    huellas_tsv="$(mktemp)"
    get_summit_conteos "$opciones" "$base" "${tablas[@]}" > "$conteos_tsv"

    local man_ver
    man_ver="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("versionMysql",""))' "$manifiesto_json")"
    local misma_ver=0
    if [[ "$man_ver" == "$version_mysql" ]]; then
        misma_ver=1
        get_summit_checksums "$opciones" "$base" "${tablas[@]}" > "$huellas_tsv"
    fi

    local tablas_txt
    tablas_txt="$(mktemp)"
    printf '%s\n' "${tablas[@]}" > "$tablas_txt"

    local res
    res="$(python3 -c '
import json, sys
man_path, tablas_path, conteos_path, huellas_path, misma_ver, man_ver, cur_ver = sys.argv[1:8]
misma = misma_ver == "1"
with open(man_path, "r", encoding="utf-8") as f:
    man = json.load(f)
with open(tablas_path, "r", encoding="utf-8") as f:
    tablas = [l.strip() for l in f if l.strip()]
conteos = {}
with open(conteos_path, "r", encoding="utf-8") as f:
    for l in f:
        if "\t" in l:
            k, v = l.rstrip("\n").split("\t", 1)
            conteos[k] = int(v)
huellas = {}
with open(huellas_path, "r", encoding="utf-8") as f:
    for l in f:
        if "\t" in l:
            k, v = l.rstrip("\n").split("\t", 1)
            huellas[k] = v

tablas_set = set(tablas)
problemas = 0
avisos = 0
filas_totales = 0
logs = []

for t in man.get("tablas", []):
    nombre = t["nombre"]
    if nombre not in tablas_set:
        problemas += 1
        logs.append(("ERROR", f"  Falta la tabla {nombre}."))
        continue
    filas = conteos.get(nombre, 0)
    filas_totales += filas
    cambio = bool(t.get("cambioDuranteLaCopia"))
    filas_bien = (filas == int(t["filas"])) or (cambio and filas == int(t.get("filasDespues", -1)))
    huella_bien = (not misma) or cambio or (huellas.get(nombre, "") == str(t.get("checksum", "")))
    if filas_bien and huella_bien:
        continue
    if cambio:
        avisos += 1
        logs.append(("AVISO", f"  {nombre}: {filas} filas (la copia registró {t[\"filas\"]} a {t.get(\"filasDespues\")}: cambió mientras se hacía)."))
    elif not filas_bien:
        problemas += 1
        logs.append(("ERROR", f"  {nombre}: {filas} filas, y la copia tenía {t[\"filas\"]}."))
    else:
        problemas += 1
        logs.append(("ERROR", f"  {nombre}: mismas filas ({filas}) pero el contenido no coincide con la copia."))

man_nombres = {t["nombre"] for t in man.get("tablas", [])}
for extra in tablas:
    if extra not in man_nombres:
        avisos += 1
        logs.append(("AVISO", f"  La tabla {extra} no figura en el manifiesto."))

detalle = f"{len(tablas)} tablas y {filas_totales} filas"
if misma:
    detalle += ", con la huella de cada tabla"
else:
    detalle += f" (sin comparar huellas: la copia es de MySQL {man_ver} y este es {cur_ver})"

for niv, msg in logs:
    print(f"LOG\t{niv}\t{msg}")
print(f"RES\t{problemas}\t{avisos}\t{detalle}")
' "$manifiesto_json" "$tablas_txt" "$conteos_tsv" "$huellas_tsv" "$misma_ver" "$man_ver" "$version_mysql")"

    rm -f "$conteos_tsv" "$huellas_tsv" "$tablas_txt"

    local tipo a b c
    while IFS=$'\t' read -r tipo a b c; do
        if [[ "$tipo" == 'LOG' ]]; then
            write_summit_registro "$b" "$a"
        elif [[ "$tipo" == 'RES' ]]; then
            printf '%s\t%s\t%s\n' "$a" "$b" "$c"
        fi
    done <<< "$res"
}

read_summit_config "$CONFIG" 1
start_summit_registro "$CFG_CARPETA_REGISTROS" 'restauraciones.log'
EQUIPO="$(hostname -s 2>/dev/null || hostname)"
write_summit_registro "=== Restauración de SUMMIT (PC $EQUIPO, usuario $(id -un))"
assert_summit_nombre_base "$CFG_BASE"
summit_require_cmd python3 'Instalalo con: sudo apt install python3'
get_summit_mysql_bin mysql >/dev/null || summit_die "No encontré mysql en $CFG_MYSQL_BIN ni en el PATH."
[[ -d "$CFG_CARPETA_RESTAURACIONES" ]] || new_summit_carpeta_privada "$CFG_CARPETA_RESTAURACIONES"

if [[ -n "$BORRAR_PRUEBA" ]]; then
    pedir_credencial_mysql
    TRABAJO="$(mktemp -d "$CFG_CARPETA_RESTAURACIONES/borrar-XXXXXX")"
    chmod 700 "$TRABAJO"
    OPCIONES="$(new_summit_opciones_mysql "$TRABAJO" "$USUARIO_MYSQL" "$CLAVE_MYSQL" "$CFG_MYSQL_SERVIDOR" "$CFG_MYSQL_PUERTO")"
    CLAVE_MYSQL=''
    invoke_summit_mysql "$OPCIONES" "DROP DATABASE IF EXISTS \`${BORRAR_PRUEBA//\`/\`\`}\`" >/dev/null
    rm -rf "$CFG_CARPETA_RESTAURACIONES/$BORRAR_PRUEBA"
    write_summit_registro "Borradas la base de prueba $BORRAR_PRUEBA y sus archivos." 'OK'
    CODIGO=0
    exit 0
fi

# --- 1. La copia y su clave
[[ -z "$ARCHIVO" ]] && ARCHIVO="$(select_summit_copia)"
[[ -f "$ARCHIVO" ]] || summit_die "No existe el archivo $ARCHIVO."
ARCHIVO="$(readlink -f "$ARCHIVO")"
write_summit_registro "Copia: $ARCHIVO ($(format_summit_tamano "$(stat -c '%s' "$ARCHIVO")"))"
SIETE_ZIP="$(get_summit_7zip)"

CLAVE=''
CLAVE_GUARDADA=0
if [[ "$PEDIR_CLAVE" -eq 0 && -f "$CFG_ARCHIVO_SECRETOS" ]]; then
    if (read_summit_secretos "$CFG_ARCHIVO_SECRETOS") 2>/dev/null; then
        read_summit_secretos "$CFG_ARCHIVO_SECRETOS"
        CLAVE="${SUMMIT_SECRETOS[ClaveCifrado]:-}"
        [[ -n "$CLAVE" ]] && CLAVE_GUARDADA=1
    else
        write_summit_registro "No se pudo usar la clave guardada en esta PC ($CFG_ARCHIVO_SECRETOS)." 'AVISO'
    fi
fi
if [[ -z "$CLAVE" ]]; then
    read -r -s -p 'Clave de cifrado de las copias (la que está anotada): ' CLAVE
    printf '\n'
fi

# --- 2. Descifrar en una carpeta privada
MARCA="$(date '+%Y%m%d_%H%M%S')"
if [[ "$REEMPLAZAR_BASE_REAL" -eq 1 ]]; then
    TRABAJO="$CFG_CARPETA_RESTAURACIONES/reemplazo_$MARCA"
else
    [[ -z "$BASE_DESTINO" ]] && BASE_DESTINO="summit_restauracion_$MARCA"
    TRABAJO="$CFG_CARPETA_RESTAURACIONES/$BASE_DESTINO"
    [[ ! -e "$TRABAJO" ]] || summit_die "Ya existe $TRABAJO: elegí otro --base-destino o borrá la prueba anterior con --borrar-prueba $BASE_DESTINO."
fi
new_summit_carpeta_privada "$TRABAJO"
write_summit_registro 'Descifrando la copia...'
RC7=0
invoke_summit_7zip "$SIETE_ZIP" "$CLAVE" '' x "-o$TRABAJO" "$ARCHIVO" || RC7=$?
if [[ "$RC7" -ne 0 ]]; then
    MOTIVO="$(get_summit_mensaje_7zip "$SUMMIT_7Z_SALIDA" "$RC7")"
    if [[ "$CLAVE_GUARDADA" -eq 1 && "$MOTIVO" == *clave* ]]; then
        MOTIVO+=' (si la copia es de antes de un cambio de clave, probá con --pedir-clave y la clave anterior)'
    fi
    summit_die "No se pudo abrir la copia: $MOTIVO."
fi

# --- 3. Revisar lo descifrado
RUTA_MANIFIESTO="$TRABAJO/manifiesto.json"
[[ -f "$RUTA_MANIFIESTO" ]] || summit_die 'La copia no tiene manifiesto.json: no parece una copia de SUMMIT.'

IFS=$'\t' read -r MAN_FORMATO MAN_FECHA MAN_EQUIPO MAN_BASE MAN_CHARSET MAN_COLACION MAN_SQL_REL MAN_SHA_SQL MAN_UP_INC MAN_UP_CARPETA MAN_UP_ARCH MAN_UP_BYTES MAN_TABLAS_CNT MAN_FILAS_COPIA MAN_CAMBIARON MAN_CLAVE_FACIAL < <(
    python3 -c '
import json, sys
m = json.load(open(sys.argv[1], "r", encoding="utf-8"))
up = m.get("uploads") or {}
tablas = m.get("tablas") or []
filas = sum(int(t.get("filas", 0)) for t in tablas)
cambiaron = sum(1 for t in tablas if t.get("cambioDuranteLaCopia"))
print("\t".join([
    str(m.get("formato", "")),
    str(m.get("fecha", "")),
    str(m.get("equipo", "")),
    str(m.get("base", "")),
    str(m.get("juegoDeCaracteres", "utf8mb4")),
    str(m.get("intercalacion", "utf8mb4_0900_ai_ci")),
    str(m.get("archivoSql", "")).replace("\\", "/"),
    str(m.get("sha256Sql", "")),
    "1" if up.get("incluidos") else "0",
    str(up.get("carpetaEnLaCopia", "uploads")),
    str(up.get("archivos", 0)),
    str(up.get("bytes", 0)),
    str(len(tablas)),
    str(filas),
    str(cambiaron),
    "1" if m.get("claveFacial") else "0",
]))
' "$RUTA_MANIFIESTO"
)

[[ "$MAN_FORMATO" == 'summit-copia-1' ]] || summit_die "Formato de copia desconocido: $MAN_FORMATO."
SQL="$TRABAJO/$MAN_SQL_REL"
[[ -f "$SQL" ]] || summit_die "Falta el volcado de la base ($MAN_SQL_REL)."
[[ "$(get_summit_hash "$SQL")" == "$MAN_SHA_SQL" ]] || summit_die 'El volcado de la base no coincide con su huella: la copia está dañada.'
test_summit_volcado_completo "$SQL" || summit_die 'El volcado de la base está incompleto.'

UPLOADS_EXTRAIDOS=''
if [[ "$MAN_UP_INC" == '1' ]]; then
    UPLOADS_EXTRAIDOS="$TRABAJO/$MAN_UP_CARPETA"
    CNT_REAL=0
    BYTES_REAL=0
    if [[ -d "$UPLOADS_EXTRAIDOS" ]]; then
        read -r CNT_REAL BYTES_REAL < <(find "$UPLOADS_EXTRAIDOS" -type f -printf '%s\n' 2>/dev/null | awk '{c++; s+=$1} END {print c+0, s+0}')
    fi
    if [[ "$CNT_REAL" -ne "$MAN_UP_ARCH" || "$BYTES_REAL" -ne "$MAN_UP_BYTES" ]]; then
        summit_die "Los archivos subidos no coinciden con el manifiesto: hay $CNT_REAL ($BYTES_REAL bytes) y la copia registró $MAN_UP_ARCH ($MAN_UP_BYTES bytes)."
    fi
fi

FECHA_HUMANA="$(date -d "$MAN_FECHA" '+%d/%m/%Y %H:%M' 2>/dev/null || echo "$MAN_FECHA")"
NOTA=''
[[ "$MAN_CAMBIARON" -gt 0 ]] && NOTA=" ($MAN_CAMBIARON tabla(s) cambiaron mientras se hacía la copia: sus filas pueden variar un poco)"
write_summit_registro "La copia es del $FECHA_HUMANA (PC $MAN_EQUIPO): base $MAN_BASE con $MAN_TABLAS_CNT tablas y unas $MAN_FILAS_COPIA filas$NOTA, y $MAN_UP_ARCH archivos subidos." 'OK'

# --- 4. MySQL
pedir_credencial_mysql
OPCIONES="$(new_summit_opciones_mysql "$TRABAJO" "$USUARIO_MYSQL" "$CLAVE_MYSQL" "$CFG_MYSQL_SERVIDOR" "$CFG_MYSQL_PUERTO")"
CLAVE_MYSQL=''
VERSION_MYSQL="$(invoke_summit_mysql "$OPCIONES" 'SELECT VERSION()' | head -n 1)"

if [[ "$REEMPLAZAR_BASE_REAL" -eq 0 ]]; then
    # ===================== MODO PRUEBA =====================
    if test_summit_base_existe "$OPCIONES" "$BASE_DESTINO"; then
        summit_die "Ya existe la base $BASE_DESTINO: elegí otro --base-destino o borrala con --borrar-prueba $BASE_DESTINO."
    fi
    BASE_CREADA="$BASE_DESTINO"
    import_summit_volcado "$OPCIONES" "$BASE_DESTINO" "$SQL" "$MAN_CHARSET" "$MAN_COLACION"
    IFS=$'\t' read -r VER_PROB VER_AVISOS VER_DETALLE < <(test_contra_manifiesto "$OPCIONES" "$BASE_DESTINO" "$RUTA_MANIFIESTO" "$VERSION_MYSQL")
    [[ "$VER_PROB" -eq 0 ]] || summit_die "La base restaurada NO coincide con la copia en $VER_PROB tabla(s) (detalle arriba)."
    write_summit_registro "Base de prueba $BASE_DESTINO restaurada y verificada: $VER_DETALLE." 'OK'
    [[ -n "$UPLOADS_EXTRAIDOS" ]] && write_summit_registro "Archivos subidos restaurados y contados: $MAN_UP_ARCH en $UPLOADS_EXTRAIDOS." 'OK'

    if [[ -f "$TRABAJO/claves/facial.txt" ]]; then
        write_summit_registro 'La copia incluye la clave del ingreso facial (con ella se leen los vectores de las caras).' 'OK'
        rm -rf "$TRABAJO/claves"
    elif [[ "$MAN_CLAVE_FACIAL" == '1' ]]; then
        write_summit_registro 'El manifiesto dice que la copia tiene la clave del ingreso facial, pero no está.' 'AVISO'
    fi
    rm -rf "$(dirname "$SQL")"

    if [[ "$BORRAR_AL_TERMINAR" -eq 1 ]]; then
        invoke_summit_mysql "$OPCIONES" "DROP DATABASE \`${BASE_DESTINO//\`/\`\`}\`" >/dev/null
        remove_summit_archivo "$OPCIONES"
        OPCIONES=''
        rm -rf "$TRABAJO"
        TRABAJO=''
        write_summit_registro 'Se borraron la base y los archivos de prueba.' 'OK'
    else
        write_summit_registro "La base $BASE_DESTINO y la carpeta $TRABAJO quedan para que las revises. Tienen datos personales: cuando termines, borralas con:" 'AVISO'
        write_summit_registro "  restaurar-copia.sh --borrar-prueba $BASE_DESTINO" 'AVISO'
    fi
    BASE_CREADA=''
    if [[ "$VER_AVISOS" -gt 0 ]]; then
        write_summit_registro "Resultado: la copia se puede restaurar ($VER_AVISOS aviso(s), ver arriba)." 'AVISO'
    else
        write_summit_registro 'Resultado: la copia se puede restaurar sin problemas.' 'OK'
    fi
    CODIGO=0
else
    # ===================== MODO REAL =====================
    REAL="$CFG_BASE"
    CARPETA_REAL="${CFG_CARPETA_UPLOADS%/}"
    printf '\n'
    summit_aviso '  ATENCIÓN: vas a REEMPLAZAR los datos en uso de SUMMIT por los de esta copia.'
    printf '    Base de datos: %s\n' "$REAL"
    printf '    Archivos:      %s (la carpeta actual queda renombrada, no se borra)\n' "$CARPETA_REAL"
    printf '    Copia del:     %s. Lo que se cargó después de esa hora se pierde.\n' "$FECHA_HUMANA"
    printf '  Antes se hace una copia de resguardo de lo actual, para poder volver atrás.\n\n'
    if [[ "$CONFIRMACION" != 'REEMPLAZAR' ]]; then
        read -r -p 'Para seguir, escribí REEMPLAZAR (en mayúsculas). Cualquier otra cosa cancela: ' RESP
        [[ "$RESP" == 'REEMPLAZAR' ]] || summit_die 'Cancelado: no se tocó nada.'
    fi

    if command -v systemctl >/dev/null 2>&1 && systemctl is-active --quiet "${CFG_SERVICIO_BACKEND}.service" 2>/dev/null; then
        assert_summit_admin 'detener el servicio del backend'
        write_summit_registro "Deteniendo el servicio $CFG_SERVICIO_BACKEND..."
        systemctl stop "${CFG_SERVICIO_BACKEND}.service"
        SERVICIO_DETENIDO="$CFG_SERVICIO_BACKEND"
    else
        get_summit_respuesta_http "$CFG_URL_BACKEND" 3
        if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 ]]; then
            summit_die "El backend está funcionando ($CFG_URL_BACKEND) fuera de un servicio systemd: cerralo y volvé a intentar."
        fi
    fi

    if test_summit_base_existe "$OPCIONES" "$REAL" && [[ "$SIN_COPIA_PREVIA" -eq 0 ]]; then
        write_summit_registro 'Copia de resguardo de lo actual...'
        ARGS_COPIA=(--etiqueta antes-de-restaurar --sin-destino-externo)
        [[ -n "$CFG_RUTA_CONFIG" ]] && ARGS_COPIA+=(--config "$CFG_RUTA_CONFIG")
        RC_C=0
        "$SCRIPT_DIR/copia-de-seguridad.sh" "${ARGS_COPIA[@]}" || RC_C=$?
        [[ "$RC_C" -ne 1 ]] || summit_die 'No se pudo hacer la copia de resguardo de lo actual: no se restauró nada. (Si la base actual está dañada, usá --sin-copia-previa.)'
        start_summit_registro "$CFG_CARPETA_REGISTROS" 'restauraciones.log'
    fi

    TEMPORAL="${REAL}_restaurando"
    assert_summit_nombre_base "$TEMPORAL"
    invoke_summit_mysql "$OPCIONES" "DROP DATABASE IF EXISTS \`${TEMPORAL//\`/\`\`}\`" >/dev/null
    BASE_CREADA="$TEMPORAL"
    import_summit_volcado "$OPCIONES" "$TEMPORAL" "$SQL" "$MAN_CHARSET" "$MAN_COLACION"
    IFS=$'\t' read -r VER_PROB VER_AVISOS VER_DETALLE < <(test_contra_manifiesto "$OPCIONES" "$TEMPORAL" "$RUTA_MANIFIESTO" "$VERSION_MYSQL")
    [[ "$VER_PROB" -eq 0 ]] || summit_die "La copia NO se restauró bien en la base temporal ($VER_PROB problema(s)): la base real no se tocó."
    write_summit_registro "Verificada en la base temporal: $VER_DETALLE." 'OK'

    write_summit_registro "Reemplazando la base $REAL..."
    invoke_summit_mysql "$OPCIONES" "DROP DATABASE IF EXISTS \`${REAL//\`/\`\`}\`" >/dev/null
    import_summit_volcado "$OPCIONES" "$REAL" "$SQL" "$MAN_CHARSET" "$MAN_COLACION"
    IFS=$'\t' read -r VER_PROB VER_AVISOS VER_DETALLE < <(test_contra_manifiesto "$OPCIONES" "$REAL" "$RUTA_MANIFIESTO" "$VERSION_MYSQL")
    [[ "$VER_PROB" -eq 0 ]] || summit_die "La base $REAL quedó distinta de la copia; la base $TEMPORAL tiene los datos verificados. Volvé a correr la restauración."
    invoke_summit_mysql "$OPCIONES" "DROP DATABASE \`${TEMPORAL//\`/\`\`}\`" >/dev/null
    BASE_CREADA=''
    write_summit_registro "Base $REAL restaurada y verificada." 'OK'

    if [[ -n "$UPLOADS_EXTRAIDOS" ]]; then
        if [[ -d "$CARPETA_REAL" ]]; then
            ANTERIOR="${CARPETA_REAL}-antes-de-restaurar-${MARCA}"
            mv "$CARPETA_REAL" "$ANTERIOR"
            write_summit_registro "La carpeta de archivos anterior quedó en $ANTERIOR."
        fi
        mkdir -p "$(dirname "$CARPETA_REAL")"
        mv "$UPLOADS_EXTRAIDOS" "$CARPETA_REAL"
        if id summit-backend >/dev/null 2>&1; then
            chown -R summit-backend:summit-backend "$CARPETA_REAL"
            chmod -R u=rwX,g=rX,o= "$CARPETA_REAL"
        fi
        write_summit_registro "Archivos subidos restaurados en $CARPETA_REAL ($MAN_UP_ARCH archivos)." 'OK'
    fi

    ARCHIVO_CLAVE_FACIAL="$TRABAJO/claves/facial.txt"
    if [[ -f "$ARCHIVO_CLAVE_FACIAL" ]]; then
        CLAVE_COPIA="$(get_summit_propiedad "$ARCHIVO_CLAVE_FACIAL" 'FACIAL_CLAVE' || true)"
        RUTA_APP="$(get_summit_ruta_config_app)"
        if [[ ! -f "$RUTA_APP" ]]; then
            write_summit_registro "No existe $RUTA_APP: no se pudo reponer la clave del ingreso facial. Corré preparar-pc.sh y volvé a restaurar." 'AVISO'
        elif [[ -n "$CLAVE_COPIA" && "$CLAVE_COPIA" != "$(get_summit_propiedad "$RUTA_APP" 'FACIAL_CLAVE' || true)" ]]; then
            set_summit_propiedad "$RUTA_APP" 'FACIAL_CLAVE' "$CLAVE_COPIA"
            initialize_summit_claves_faciales "$RUTA_APP" >/dev/null
            write_summit_registro 'Clave del ingreso facial repuesta desde la copia: los vectores de las caras se pueden leer.' 'OK'
            write_summit_registro 'Si el servicio de la cámara está instalado en esta PC, actualizá su token si cambió.' 'AVISO'
        elif [[ -n "$CLAVE_COPIA" ]]; then
            write_summit_registro 'La clave del ingreso facial ya era la de la copia.' 'OK'
        fi
    elif [[ "$MAN_CLAVE_FACIAL" == '1' ]]; then
        write_summit_registro 'El manifiesto dice que la copia tiene la clave del ingreso facial, pero no está: los vectores restaurados pueden no leerse (habría que volver a enrolar).' 'AVISO'
    fi

    if [[ -n "$SERVICIO_DETENIDO" ]]; then
        systemctl start "${SERVICIO_DETENIDO}.service"
        write_summit_registro "Servicio $SERVICIO_DETENIDO arrancado de nuevo."
        SERVICIO_DETENIDO=''
    fi
    write_summit_registro 'Restauración terminada. Entrá a SUMMIT y revisá que esté todo; después corré doctor.sh.' 'OK'
    CODIGO=0
fi
