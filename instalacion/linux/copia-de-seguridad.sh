#!/usr/bin/env bash
# Copia de seguridad de SUMMIT: la base de datos y los archivos subidos, en un solo archivo 7z cifrado (AES-256).

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: copia-de-seguridad.sh [opciones]

1. Vuelca la base con mysqldump (en una transacción: SUMMIT puede seguir usándose mientras tanto).
2. Arma summit-copia-AAAA-MM-DD_HHMM.7z con el volcado, la carpeta de uploads, manifiesto.json y LEEME.txt
   (cifrado AES-256 con nombres ocultos, más FACIAL_CLAVE si el ingreso facial está instalado).
3. Prueba el archivo con 7z, lo copia a DESTINO_EXTERNO si existe y rota copias viejas.

Códigos de salida: 0 = copia hecha; 2 = copia hecha, con avisos; 1 = error.

Opciones:
  --config RUTA           Archivo summit.conf
  --etiqueta TEXTO        Texto agregado al nombre del archivo (solo [a-z0-9-])
  --sin-destino-externo   No copia al destino externo
  --elevar                Pide sudo si no sos root y espera Enter al terminar
  --pausa                 Espera Enter al terminar
  -h, --help              Muestra esta ayuda
EOF
}

CONFIG=''
ETIQUETA=''
SIN_DESTINO_EXTERNO=0
ELEVAR=0
PAUSA=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --config)              CONFIG="${2:-}"; shift 2 ;;
        --etiqueta)            ETIQUETA="${2:-}"; shift 2 ;;
        --sin-destino-externo) SIN_DESTINO_EXTERNO=1; shift ;;
        --elevar)              ELEVAR=1; shift ;;
        --pausa)               PAUSA=1; shift ;;
        -h|--help)             uso; exit 0 ;;
        *)                     summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

[[ "$ETIQUETA" =~ ^[a-z0-9-]{0,40}$ ]] || summit_die "Etiqueta inválida: '$ETIQUETA' (solo minúsculas, números y guiones)."

if [[ "$ELEVAR" -eq 1 ]] && ! test_summit_admin; then
    start_summit_como_admin "$0" "$@"
fi

copy_al_destino_externo() {
    local archivo="$1"
    local hash="$2"
    local carpeta="$3"

    # Si está bajo /mnt o /media y el padre inmediato es un punto de montaje sin montar, avisar claro
    local base_carpeta="$carpeta"
    while [[ "$base_carpeta" != '/' && ! -e "$base_carpeta" ]]; do
        base_carpeta="$(dirname "$base_carpeta")"
    done
    if [[ "$carpeta" =~ ^/(mnt|media)/[^/]+ ]]; then
        local punto="${BASH_REMATCH[0]}"
        if command -v mountpoint >/dev/null 2>&1 && ! mountpoint -q "$punto" 2>/dev/null; then
            printf 'el disco externo %s no está montado\n' "$punto" >&2
            return 1
        fi
    fi

    mkdir -p "$carpeta"
    local final="$carpeta/$(basename "$archivo")"
    local parcial="$final.parcial"
    cp -f "$archivo" "$parcial"
    if [[ "$(get_summit_hash "$parcial")" != "$hash" ]]; then
        rm -f "$parcial"
        printf 'el archivo copiado quedó distinto del original\n' >&2
        return 1
    fi
    mv -f "$parcial" "$final"
    printf '%s\n' "$final"
}

remove_copias_viejas() {
    local carpeta="$1"
    local dias="$2"
    local minimas="$3"
    [[ "$dias" -gt 0 && -d "$carpeta" ]] || return 0

    local limite orden=0 epoch archivo
    limite=$(( $(date +%s) - dias * 86400 ))
    while IFS=$'\t' read -r epoch archivo; do
        [[ -z "$archivo" ]] && continue
        orden=$((orden + 1))
        if [[ "$orden" -le "$minimas" || "$epoch" -ge "$limite" ]]; then
            continue
        fi
        rm -f "$archivo"
        write_summit_registro "Borrada por tener más de $dias días: $archivo"
    done < <(get_summit_copias "$carpeta")

    find "$carpeta" -maxdepth 1 -type f -name 'summit-copia-*.parcial' -mtime +0 -delete 2>/dev/null || true
    find "$carpeta" -maxdepth 1 -type d -name '.preparando-*' -mtime +0 -exec rm -rf {} + 2>/dev/null || true
}

INICIO_EPOCH="$(date +%s)"
INICIO_ISO="$(date --iso-8601=seconds)"
INICIO_COMP="$(date '+%Y-%m-%d_%H%M')"
INICIO_COMP_SEG="$(date '+%Y-%m-%d_%H%M%S')"
INICIO_HUMANO="$(date '+%d/%m/%Y %H:%M')"
INICIO_TAG="$(date '+%Y%m%d-%H%M%S')"

CODIGO_SALIDA=1
AVISOS=()
EST_RESULTADO='error'
EST_ARCHIVO=''
EST_CARPETA=''
EST_BYTES=''
EST_SHA256=''
EST_EXTERNO='no configurado'
EST_MENSAJE=''
EST_ULTIMA_CORRECTA=''

PREPARACION=''
OPCIONES=''
PARCIAL=''

finalizar() {
    local rc=$?
    set +e
    remove_summit_archivo "$OPCIONES"
    [[ -n "$PARCIAL" && -f "$PARCIAL" ]] && rm -f "$PARCIAL"
    [[ -n "$PREPARACION" && -d "$PREPARACION" ]] && rm -rf "$PREPARACION"

    local duracion=$(( $(date +%s) - INICIO_EPOCH ))
    if [[ "$CODIGO_SALIDA" -eq 1 && -z "$EST_MENSAJE" && -n "${SUMMIT_ULTIMO_ERROR:-}" ]]; then
        EST_MENSAJE="$SUMMIT_ULTIMO_ERROR"
    elif [[ "$CODIGO_SALIDA" -ne 1 && "${#AVISOS[@]}" -gt 0 ]]; then
        EST_MENSAJE="$(IFS=' | '; printf '%s' "${AVISOS[*]}")"
    fi
    if [[ -n "${CFG_CARPETA_COPIAS:-}" && -d "${CFG_CARPETA_COPIAS:-}" ]] && command -v python3 >/dev/null 2>&1; then
        python3 -c '
import json, sys
ruta = sys.argv[1]
data = {
    "fecha": sys.argv[2],
    "resultado": sys.argv[3],
    "archivo": sys.argv[4] or None,
    "carpeta": sys.argv[5] or None,
    "bytes": int(sys.argv[6]) if sys.argv[6] else None,
    "sha256": sys.argv[7] or None,
    "destinoExterno": sys.argv[8],
    "mensaje": sys.argv[9],
    "duracionSegundos": int(sys.argv[10]),
    "ultimaCopiaCorrecta": sys.argv[11] or None,
}
with open(ruta, "w", encoding="utf-8", newline="\n") as f:
    json.dump(data, f, indent=2, ensure_ascii=False)
    f.write("\n")
' "$CFG_CARPETA_COPIAS/estado-copias.json" \
  "$INICIO_ISO" "$EST_RESULTADO" "$EST_ARCHIVO" "$EST_CARPETA" \
  "$EST_BYTES" "$EST_SHA256" "$EST_EXTERNO" "$EST_MENSAJE" \
  "$duracion" "$EST_ULTIMA_CORRECTA" 2>/dev/null || true
    fi

    local nivel='OK'
    [[ "$CODIGO_SALIDA" -eq 2 ]] && nivel='AVISO'
    [[ "$CODIGO_SALIDA" -eq 1 ]] && nivel='ERROR'
    write_summit_registro "=== Fin (código $CODIGO_SALIDA, ${duracion} s)" "$nivel"

    if [[ "$PAUSA" -eq 1 ]]; then
        read -r -p 'Apretá Enter para cerrar' _ || true
    fi
    exit "$CODIGO_SALIDA"
}
trap finalizar EXIT

ejecutar() {
    read_summit_config "$CONFIG"
    start_summit_registro "$CFG_CARPETA_REGISTROS" 'copias.log'
    local equipo usuario
    equipo="$(hostname -s 2>/dev/null || hostname)"
    usuario="$(id -un)"
    write_summit_registro "=== Copia de seguridad de SUMMIT (PC $equipo, usuario $usuario, scripts $SUMMIT_VERSION_SCRIPTS)"
    assert_summit_nombre_base "$CFG_BASE"
    summit_require_cmd python3 'Instalalo con: sudo apt install python3'

    local ruta_estado="$CFG_CARPETA_COPIAS/estado-copias.json"
    if [[ -f "$ruta_estado" ]]; then
        EST_ULTIMA_CORRECTA="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("ultimaCopiaCorrecta") or "")' "$ruta_estado" 2>/dev/null || true)"
    fi

    local siete_zip mysqldump_bin
    siete_zip="$(get_summit_7zip)"
    mysqldump_bin="$(get_summit_mysql_bin mysqldump)" || summit_die "No encontré mysqldump en $CFG_MYSQL_BIN ni en el PATH."

    read_summit_secretos "$CFG_ARCHIVO_SECRETOS"
    local mysql_u="${SUMMIT_SECRETOS[MysqlUsuario]:-}"
    local mysql_c="${SUMMIT_SECRETOS[MysqlClave]:-}"
    local clave_cifrado="${SUMMIT_SECRETOS[ClaveCifrado]:-}"
    [[ -n "$mysql_u" && -n "$mysql_c" ]] || summit_die "Falta el usuario de MySQL para las copias en $CFG_ARCHIVO_SECRETOS: corré crear-usuarios-mysql.sh."
    [[ -n "$clave_cifrado" ]] || summit_die "Falta la clave de cifrado en $CFG_ARCHIVO_SECRETOS: corré guardar-clave-copias.sh."
    if PROBLEMA="$(test_summit_clave_cifrado "$clave_cifrado")"; then
        summit_die "La clave de cifrado guardada $PROBLEMA."
    fi

    [[ -d "$CFG_CARPETA_COPIAS" ]] || new_summit_carpeta_privada "$CFG_CARPETA_COPIAS"
    local sufijo='' nombre destino
    [[ -n "$ETIQUETA" ]] && sufijo="-$ETIQUETA"
    nombre="summit-copia-${INICIO_COMP}${sufijo}.7z"
    [[ -e "$CFG_CARPETA_COPIAS/$nombre" ]] && nombre="summit-copia-${INICIO_COMP_SEG}${sufijo}.7z"
    destino="$CFG_CARPETA_COPIAS/$nombre"
    [[ ! -e "$destino" ]] || summit_die "Ya hay una copia con el nombre $nombre."

    PREPARACION="$CFG_CARPETA_COPIAS/.preparando-$INICIO_TAG"
    new_summit_carpeta_privada "$PREPARACION"
    local contenido="$PREPARACION/contenido"
    mkdir -p "$contenido/base"
    OPCIONES="$(new_summit_opciones_mysql "$PREPARACION" "$mysql_u" "$mysql_c" "$CFG_MYSQL_SERVIDOR" "$CFG_MYSQL_PUERTO")"

    local consulta datos_srv version_mysql charset colacion bytes_base
    consulta="SELECT VERSION(), (SELECT default_character_set_name FROM information_schema.schemata WHERE schema_name = '$CFG_BASE'), (SELECT default_collation_name FROM information_schema.schemata WHERE schema_name = '$CFG_BASE'), (SELECT IFNULL(SUM(data_length + index_length), 0) FROM information_schema.tables WHERE table_schema = '$CFG_BASE')"
    datos_srv="$(invoke_summit_mysql "$OPCIONES" "$consulta" | head -n 1)"
    IFS=$'\t' read -r version_mysql charset colacion bytes_base <<< "$datos_srv"
    if [[ -z "$charset" || "$charset" == 'NULL' ]]; then
        summit_die "MySQL no muestra la base $CFG_BASE: no existe o el usuario $mysql_u no tiene permiso para leerla."
    fi

    local carpeta_uploads="${CFG_CARPETA_UPLOADS%/}"
    local hay_uploads=0 cantidad_uploads=0 bytes_uploads=0
    if [[ -d "$carpeta_uploads" ]]; then
        hay_uploads=1
        read -r cantidad_uploads bytes_uploads < <(find "$carpeta_uploads" -type f -printf '%s\n' 2>/dev/null | awk '{c++; s+=$1} END {print c+0, s+0}')
    else
        AVISOS+=("No existe la carpeta de archivos subidos ($carpeta_uploads): la copia va solo con la base.")
        write_summit_registro "${AVISOS[-1]}" 'AVISO'
    fi

    local necesario libre
    necesario="$(awk -v bb="$bytes_base" -v bu="$bytes_uploads" 'BEGIN {printf "%.0f", bb*3 + bu*1.1 + 209715200}')"
    libre="$(get_summit_espacio_libre "$CFG_CARPETA_COPIAS" || true)"
    if [[ -n "$libre" && "$libre" -lt "$necesario" ]]; then
        summit_die "No hay lugar en el disco de $CFG_CARPETA_COPIAS: quedan $(format_summit_tamano "$libre") y la copia necesita unos $(format_summit_tamano "$necesario")."
    fi

    local tablas=()
    mapfile -t tablas < <(get_summit_tablas "$OPCIONES" "$CFG_BASE")

    declare -A conteos_antes=() huellas_antes=() conteos_despues=() huellas_despues=()
    local t c
    while IFS=$'\t' read -r t c; do [[ -n "$t" ]] && conteos_antes["$t"]="$c"; done < <(get_summit_conteos "$OPCIONES" "$CFG_BASE" "${tablas[@]}")
    while IFS=$'\t' read -r t c; do [[ -n "$t" ]] && huellas_antes["$t"]="$c"; done < <(get_summit_checksums "$OPCIONES" "$CFG_BASE" "${tablas[@]}")

    local archivo_sql="$contenido/base/${CFG_BASE}.sql"
    write_summit_registro "Volcando la base $CFG_BASE (${#tablas[@]} tablas, MySQL $version_mysql)..."
    local dump_err rc_dump=0
    dump_err="$(timeout 7200 "$mysqldump_bin" \
        "--defaults-file=$OPCIONES" \
        --single-transaction \
        --skip-lock-tables \
        --routines --events --triggers \
        --hex-blob \
        --default-character-set=utf8mb4 \
        --set-gtid-purged=OFF \
        --no-tablespaces \
        "--result-file=$archivo_sql" \
        "$CFG_BASE" 2>&1)" || rc_dump=$?
    if [[ "$rc_dump" -ne 0 ]]; then
        summit_die "mysqldump falló (código $rc_dump): $dump_err"
    fi
    if [[ -n "$dump_err" ]]; then
        while IFS= read -r l; do
            [[ -n "$l" ]] && write_summit_registro "mysqldump: $l" 'AVISO'
        done <<< "$dump_err"
    fi
    test_summit_volcado_completo "$archivo_sql" || summit_die 'El volcado quedó incompleto (no termina con "Dump completed").'

    while IFS=$'\t' read -r t c; do [[ -n "$t" ]] && conteos_despues["$t"]="$c"; done < <(get_summit_conteos "$OPCIONES" "$CFG_BASE" "${tablas[@]}")
    while IFS=$'\t' read -r t c; do [[ -n "$t" ]] && huellas_despues["$t"]="$c"; done < <(get_summit_checksums "$OPCIONES" "$CFG_BASE" "${tablas[@]}")

    local detalle_tsv="$PREPARACION/tablas.tsv"
    : > "$detalle_tsv"
    local total_filas=0 ca cd ha hd cambio
    for t in "${tablas[@]}"; do
        [[ -z "$t" ]] && continue
        ca="${conteos_antes[$t]:-0}"
        cd="${conteos_despues[$t]:-0}"
        ha="${huellas_antes[$t]:-}"
        hd="${huellas_despues[$t]:-}"
        cambio=0
        if [[ "$ca" != "$cd" || "$ha" != "$hd" ]]; then
            cambio=1
            write_summit_registro "La tabla $t cambió durante la copia (es normal si alguien estaba usando SUMMIT)."
        fi
        total_filas=$((total_filas + ca))
        printf '%s\t%s\t%s\t%s\t%s\n' "$t" "$ca" "$cd" "$ha" "$cambio" >> "$detalle_tsv"
    done

    local clave_facial=''
    clave_facial="$(get_summit_propiedad "$(get_summit_ruta_config_app)" 'FACIAL_CLAVE' || true)"
    if [[ -n "$clave_facial" ]]; then
        mkdir -p "$contenido/claves"
        printf 'FACIAL_CLAVE=%s\n' "$clave_facial" > "$contenido/claves/facial.txt"
    fi

    local ver_mysqldump bytes_sql sha_sql uploads_leaf
    ver_mysqldump="$("$mysqldump_bin" --version 2>&1 | head -n 1)"
    bytes_sql="$(stat -c '%s' "$archivo_sql")"
    sha_sql="$(get_summit_hash "$archivo_sql")"
    uploads_leaf="$(basename "$carpeta_uploads")"

    python3 -c '
import json, sys
tsv, dst = sys.argv[1], sys.argv[2]
tablas = []
with open(tsv, "r", encoding="utf-8") as f:
    for line in f:
        nombre, ca, cd, ha, chg = line.rstrip("\n").split("\t")
        tablas.append({
            "nombre": nombre,
            "filas": int(ca),
            "filasDespues": int(cd),
            "checksum": ha,
            "cambioDuranteLaCopia": chg == "1",
        })
manifiesto = {
    "formato": "summit-copia-1",
    "fecha": sys.argv[3],
    "equipo": sys.argv[4],
    "base": sys.argv[5],
    "juegoDeCaracteres": sys.argv[6],
    "intercalacion": sys.argv[7],
    "versionMysql": sys.argv[8],
    "versionMysqldump": sys.argv[9],
    "archivoSql": f"base/{sys.argv[5]}.sql",
    "bytesSql": int(sys.argv[10]),
    "sha256Sql": sys.argv[11],
    "tablas": tablas,
    "uploads": {
        "incluidos": sys.argv[12] == "1",
        "carpetaOriginal": sys.argv[13],
        "carpetaEnLaCopia": sys.argv[14],
        "archivos": int(sys.argv[15]),
        "bytes": int(sys.argv[16]),
    },
    "claveFacial": bool(sys.argv[17]),
    "versionScripts": sys.argv[18],
}
with open(dst, "w", encoding="utf-8", newline="\n") as f:
    json.dump(manifiesto, f, indent=2, ensure_ascii=False)
    f.write("\n")
' "$detalle_tsv" "$contenido/manifiesto.json" \
  "$INICIO_ISO" "$equipo" "$CFG_BASE" "$charset" "$colacion" \
  "$version_mysql" "$ver_mysqldump" "$bytes_sql" "$sha_sql" \
  "$hay_uploads" "$carpeta_uploads" "$uploads_leaf" "$cantidad_uploads" "$bytes_uploads" \
  "$clave_facial" "$SUMMIT_VERSION_SCRIPTS"

    local linea_facial=''
    if [[ -n "$clave_facial" ]]; then
        linea_facial="  claves/facial.txt         la clave que cifra los vectores del ingreso facial (la repone restaurar-copia.sh)"$'\n'
    fi
    cat > "$contenido/LEEME.txt" <<EOF
SUMMIT - Copia de seguridad
===========================

Fecha: $INICIO_HUMANO      PC: $equipo

Esta copia tiene la base de datos de SUMMIT y los archivos subidos (certificados médicos y fotos de los socios).
Son datos personales y de salud (Ley 25.326): no la compartas y guardala solo en lugares seguros.

Contenido:
  base/${CFG_BASE}.sql    la base de datos (${#tablas[@]} tablas, $total_filas filas), volcada con mysqldump
  ${uploads_leaf}/    los archivos subidos ($cantidad_uploads archivos)
  manifiesto.json           detalle técnico para verificar una restauración (filas y huellas de cada tabla)
${linea_facial}
Cómo restaurarla: con restaurar-copia.sh (o restaurar-copia.ps1 en Windows). Primero se prueba en una base nueva;
la base real se reemplaza solo si lo confirmás escribiendo REEMPLAZAR.
EOF

    write_summit_registro "Comprimiendo y cifrando: base ($(format_summit_tamano "$bytes_sql")) y $cantidad_uploads archivos ($(format_summit_tamano "$bytes_uploads"))..."
    PARCIAL="$destino.parcial"
    local entradas=('manifiesto.json' 'LEEME.txt' 'base')
    [[ -n "$clave_facial" ]] && entradas+=('claves')
    [[ "$hay_uploads" -eq 1 ]] && entradas+=("$carpeta_uploads")

    local rc7=0
    invoke_summit_7zip "$siete_zip" "$clave_cifrado" "$contenido" a -t7z -mx=5 -mhe=on -mmt=on -ssw -p "$PARCIAL" "${entradas[@]}" || rc7=$?
    if [[ "$rc7" -eq 1 ]]; then
        AVISOS+=("7-Zip avisó: $(get_summit_mensaje_7zip "$SUMMIT_7Z_SALIDA" "$rc7")")
        write_summit_registro "${AVISOS[-1]}" 'AVISO'
    elif [[ "$rc7" -ne 0 ]]; then
        summit_die "7-Zip no pudo armar la copia: $(get_summit_mensaje_7zip "$SUMMIT_7Z_SALIDA" "$rc7")"
    fi

    rc7=0
    invoke_summit_7zip "$siete_zip" "$clave_cifrado" '' t "$PARCIAL" || rc7=$?
    if [[ "$rc7" -ne 0 ]]; then
        summit_die "La copia no pasó la prueba de 7-Zip: $(get_summit_mensaje_7zip "$SUMMIT_7Z_SALIDA" "$rc7")"
    fi

    mv -f "$PARCIAL" "$destino"
    PARCIAL=''
    local hash_final bytes_final
    hash_final="$(get_summit_hash "$destino")"
    bytes_final="$(stat -c '%s' "$destino")"
    EST_ARCHIVO="$nombre"
    EST_CARPETA="$CFG_CARPETA_COPIAS"
    EST_BYTES="$bytes_final"
    EST_SHA256="$hash_final"
    write_summit_registro "Copia lista y probada: $destino ($(format_summit_tamano "$bytes_final"), SHA-256 $hash_final)" 'OK'

    if [[ -n "$CFG_DESTINO_EXTERNO" && "$SIN_DESTINO_EXTERNO" -eq 0 ]]; then
        local err_ext='' copia_externa=''
        if copia_externa="$(copy_al_destino_externo "$destino" "$hash_final" "$CFG_DESTINO_EXTERNO" 2>&1)"; then
            EST_EXTERNO='ok'
            write_summit_registro "Copiada al destino externo: $copia_externa" 'OK'
            remove_copias_viejas "$CFG_DESTINO_EXTERNO" "$CFG_DIAS_RETENCION_EXTERNO" "$CFG_COPIAS_MINIMAS"
        else
            EST_EXTERNO="error: $copia_externa"
            AVISOS+=("No se pudo copiar al destino externo ($CFG_DESTINO_EXTERNO): $copia_externa")
            write_summit_registro "${AVISOS[-1]}" 'AVISO'
        fi
    elif [[ "$SIN_DESTINO_EXTERNO" -eq 1 ]]; then
        EST_EXTERNO='no se usó en esta copia'
    fi

    remove_copias_viejas "$CFG_CARPETA_COPIAS" "$CFG_DIAS_RETENCION" "$CFG_COPIAS_MINIMAS"

    EST_ULTIMA_CORRECTA="$(date --iso-8601=seconds)"
    if [[ "${#AVISOS[@]}" -gt 0 ]]; then
        EST_RESULTADO='con avisos'
        CODIGO_SALIDA=2
    else
        EST_RESULTADO='ok'
        CODIGO_SALIDA=0
    fi
}

ejecutar

