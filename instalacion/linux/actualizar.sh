#!/usr/bin/env bash
# Actualiza SUMMIT a una versión nueva sin perder datos (y permite volver a la anterior).

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: actualizar.sh [opciones]

1. Compila la versión nueva en /opt/summit/actualizacion mientras la actual sigue andando.
2. Hace una copia de seguridad (summit-copia-...-antes-de-actualizar.7z). Si falla, no sigue.
3. Guarda la versión actual en /opt/summit/versiones/anterior.
4. Detiene el backend, pone la versión nueva y lo vuelve a arrancar.
5. Espera a que responda y aplica ajustes de configuración (Caddyfile y ddl-auto=validate).
6. Si el ingreso facial está instalado, actualiza summit-facial.
7. Corre el chequeo (doctor.sh).

Opciones:
  --config RUTA    Archivo summit.conf
  --codigo RUTA    Carpeta del código nuevo (por defecto /opt/summit/codigo)
  --volver-atras   Vuelve a la versión anterior guardada en versiones/anterior
  --simular        Compila y hace la copia, pero no toca el servicio ni la versión instalada
  -h, --help       Muestra esta ayuda
EOF
}

CONFIG=''
CODIGO=''
VOLVER_ATRAS=0
SIMULAR=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --config)       CONFIG="${2:-}"; shift 2 ;;
        --codigo)       CODIGO="${2:-}"; shift 2 ;;
        --volver-atras) VOLVER_ATRAS=1; shift ;;
        --simular)      SIMULAR=1; shift ;;
        -h|--help)      uso; exit 0 ;;
        *)              summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

wait_summit_backend() {
    local seg="${1:-180}"
    local limite=$(( $(date +%s) + seg ))
    while [[ "$(date +%s)" -lt "$limite" ]]; do
        get_summit_respuesta_http "${CFG_URL_BACKEND%/}/api/planes" 5
        if [[ "$SUMMIT_HTTP_RESPONDE" -eq 1 && ",200,401,403," == *",$SUMMIT_HTTP_ESTADO,"* ]]; then
            return 0
        fi
        sleep 3
    done
    return 1
}

switch_summit_version() {
    local origen="$1"
    local titulo="$2"
    local servicio="$CFG_SERVICIO_BACKEND"
    systemctl list-unit-files "${servicio}.service" 2>/dev/null | grep -q "^${servicio}\.service" || summit_die "No existe el servicio $servicio: instalalo con instalar-servicios.sh."

    write_summit_registro "Deteniendo $servicio..."
    systemctl stop "${servicio}.service"
    local carpeta_app="$CFG_RAIZ/app"
    cp -f "$origen/app/summit-backend.jar" "$carpeta_app/summit-backend.jar"
    if id summit-backend >/dev/null 2>&1; then
        chown root:summit-backend "$carpeta_app/summit-backend.jar"
        chmod 640 "$carpeta_app/summit-backend.jar"
    fi
    [[ -f "$origen/app/version.txt" ]] && cp -f "$origen/app/version.txt" "$carpeta_app/version.txt"
    copy_summit_web "$origen/web" "$CFG_RAIZ/web"
    if id summit-web >/dev/null 2>&1; then
        chown -R root:summit-web "$CFG_RAIZ/web"
        chmod -R u=rwX,g=rX,o= "$CFG_RAIZ/web"
    fi
    write_summit_registro "Arrancando $servicio con $titulo..."
    systemctl start "${servicio}.service"
}

read_summit_config "$CONFIG"
if [[ "$SIMULAR" -eq 0 ]]; then
    assert_summit_admin 'actualizar SUMMIT'
fi
start_summit_registro "$CFG_CARPETA_REGISTROS" 'actualizaciones.log'
RAIZ="$CFG_RAIZ"
ANTERIOR="$RAIZ/versiones/anterior"

if [[ "$VOLVER_ATRAS" -eq 1 ]]; then
    write_summit_registro '=== Volver a la versión anterior'
    [[ -f "$ANTERIOR/app/summit-backend.jar" ]] || summit_die "No hay una versión anterior guardada en $ANTERIOR."
    if [[ "$SIMULAR" -eq 1 ]]; then
        write_summit_registro "[simulación] volvería a la versión de $ANTERIOR" 'AVISO'
        exit 0
    fi
    CONFIG_APP="$(get_summit_ruta_config_app)"
    if [[ "$(get_summit_propiedad "$CONFIG_APP" 'spring.jpa.hibernate.ddl-auto' || true)" == 'validate' ]]; then
        set_summit_propiedad "$CONFIG_APP" 'spring.jpa.hibernate.ddl-auto' 'update'
        write_summit_registro 'Esquema de la base: vuelve a "update" para la versión anterior.'
    fi
    switch_summit_version "$ANTERIOR" 'la versión anterior'
    wait_summit_backend 180 || summit_die "El backend no respondió. Mirá $CFG_CARPETA_REGISTROS/summit-backend.log."
    write_summit_registro 'Volvió la versión anterior y el backend responde.' 'OK'
else
    write_summit_registro '=== Actualización de SUMMIT'
    if [[ -z "$CODIGO" ]]; then
        ARRIBA="$(dirname "$SCRIPT_DIR")"
        RAIZ_REPO="$(dirname "$ARRIBA")"
        if [[ -f "$ARRIBA/summit-backend/pom.xml" ]]; then
            CODIGO="$ARRIBA"
        elif [[ -f "$RAIZ_REPO/summit-backend/pom.xml" ]]; then
            CODIGO="$RAIZ_REPO"
        else
            CODIGO="$RAIZ/codigo"
        fi
    fi
    NUEVA="$RAIZ/actualizacion"
    rm -rf "$NUEVA"

    write_summit_registro "1/4 Compilando la versión nueva desde $CODIGO (SUMMIT sigue funcionando)..."
    "$SCRIPT_DIR/compilar.sh" --codigo "$CODIGO" --salida "$NUEVA" || summit_die 'La compilación falló: no se cambió nada.'
    start_summit_registro "$CFG_CARPETA_REGISTROS" 'actualizaciones.log'

    write_summit_registro '2/4 Copia de seguridad antes de actualizar...'
    ARGS_COPIA=(--etiqueta antes-de-actualizar)
    [[ -n "$CFG_RUTA_CONFIG" ]] && ARGS_COPIA+=(--config "$CFG_RUTA_CONFIG")
    RC_C=0
    "$SCRIPT_DIR/copia-de-seguridad.sh" "${ARGS_COPIA[@]}" || RC_C=$?
    [[ "$RC_C" -ne 1 ]] || summit_die 'La copia de seguridad falló: no se actualizó nada.'
    start_summit_registro "$CFG_CARPETA_REGISTROS" 'actualizaciones.log'

    if [[ "$SIMULAR" -eq 1 ]]; then
        write_summit_registro "[simulación] guardaría la versión actual en $ANTERIOR, detendría $CFG_SERVICIO_BACKEND, pondría la de $NUEVA y lo arrancaría." 'AVISO'
        exit 0
    fi

    write_summit_registro "3/4 Guardando la versión actual en $ANTERIOR..."
    rm -rf "$ANTERIOR"
    mkdir -p "$ANTERIOR/app"
    cp -f "$RAIZ/app/summit-backend.jar" "$ANTERIOR/app/"
    [[ -f "$RAIZ/app/version.txt" ]] && cp -f "$RAIZ/app/version.txt" "$ANTERIOR/app/"
    cp -a "$RAIZ/web" "$ANTERIOR/web"

    write_summit_registro '4/4 Cambiando de versión...'
    switch_summit_version "$NUEVA" 'la versión nueva'
    if ! wait_summit_backend 180; then
        summit_die "La versión nueva no respondió en 3 minutos. Para volver a la anterior: actualizar.sh --volver-atras. El motivo suele estar al final de $CFG_CARPETA_REGISTROS/summit-backend.log."
    fi
    rm -rf "$NUEVA"
    write_summit_registro 'Versión nueva funcionando.' 'OK'
    if [[ -f "$RAIZ/app/version.txt" ]]; then
        while IFS= read -r l; do
            write_summit_registro "  $l"
        done < "$RAIZ/app/version.txt"
    fi

    write_summit_registro 'Ajustes de configuración de la versión nueva...'
    update_summit_caddyfile
    set_summit_esquema_validado wait_summit_backend

    if [[ -f "$CFG_CARPETA_FACIAL/servicio.py" ]]; then
        write_summit_registro 'Actualizando el servicio de la cámara (ingreso facial)...'
        ARGS_FACIAL=(--actualizar --codigo "$CODIGO")
        [[ -n "$CFG_RUTA_CONFIG" ]] && ARGS_FACIAL+=(--config "$CFG_RUTA_CONFIG")
        if ! "$SCRIPT_DIR/instalar-facial.sh" "${ARGS_FACIAL[@]}"; then
            write_summit_registro "No se pudo actualizar el servicio de la cámara: mirá $CFG_CARPETA_REGISTROS/facial.log. SUMMIT y el ingreso por DNI andan igual." 'AVISO'
        fi
        start_summit_registro "$CFG_CARPETA_REGISTROS" 'actualizaciones.log'
        REG_VIEJO="$CFG_CARPETA_FACIAL/logs/camara.log.1"
        if [[ -f "$REG_VIEJO" ]]; then
            rm -f "$REG_VIEJO"
            write_summit_registro 'Se borró el registro viejo de la cámara (camara.log.1, con nombres de socios).' 'OK'
        fi
    fi
fi

ARGS_DOC=()
[[ -n "$CFG_RUTA_CONFIG" ]] && ARGS_DOC+=(--config "$CFG_RUTA_CONFIG")
"$SCRIPT_DIR/doctor.sh" "${ARGS_DOC[@]}" || true
