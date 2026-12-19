#!/usr/bin/env bash
# Programa (o quita) la copia de seguridad diaria de SUMMIT mediante systemd timer.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: programar-copia.sh [opciones]

Crea las unidades systemd <TAREA_COPIA>.timer y <TAREA_COPIA>.service para ejecutar
copia-de-seguridad.sh todos los días a la hora indicada (por defecto 23:00).
Con Persistent=true, si la PC estaba apagada a esa hora, la copia corre apenas se prende.

Opciones:
  --hora HH:MM           Hora diaria en formato 24h (por defecto 23:00)
  --quitar               Borra la programación (las copias existentes no se tocan)
  --probar-ahora         Ejecuta la copia programada ahora y muestra el resultado
  --como-usuario-actual  Usa systemd de usuario (~/.config/systemd/user) en lugar de sistema
  --config RUTA          Archivo summit.conf
  -h, --help             Muestra esta ayuda
EOF
}

HORA='23:00'
HORA_DADA=0
QUITAR=0
PROBAR_AHORA=0
COMO_USUARIO=0
CONFIG=''

while [[ $# -gt 0 ]]; do
    case "$1" in
        --hora)                HORA="${2:-}"; HORA_DADA=1; shift 2 ;;
        --quitar)              QUITAR=1; shift ;;
        --probar-ahora)        PROBAR_AHORA=1; shift ;;
        --como-usuario-actual) COMO_USUARIO=1; shift ;;
        --config)              CONFIG="${2:-}"; shift 2 ;;
        -h|--help)             uso; exit 0 ;;
        *)                     summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

[[ "$HORA" =~ ^([01][0-9]|2[0-3]):[0-5][0-9]$ ]] || summit_die "Hora inválida: '$HORA' (usá formato HH:MM, ej: 23:00)."
summit_require_cmd systemctl 'Se requiere systemd para programar la copia.'

read_summit_config "$CONFIG"
NOMBRE="$CFG_TAREA_COPIA"

if [[ "$COMO_USUARIO" -eq 1 ]]; then
    UNIT_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user"
    SCTL=(systemctl --user)
else
    UNIT_DIR='/etc/systemd/system'
    SCTL=(systemctl)
fi

SVC_FILE="$UNIT_DIR/${NOMBRE}.service"
TMR_FILE="$UNIT_DIR/${NOMBRE}.timer"

if [[ "$QUITAR" -eq 1 ]]; then
    if [[ ! -f "$TMR_FILE" && ! -f "$SVC_FILE" ]]; then
        printf 'No hay ninguna tarea %s para quitar.\n' "$NOMBRE"
        exit 0
    fi
    [[ "$COMO_USUARIO" -eq 0 ]] && assert_summit_admin 'quitar la tarea programada del sistema'
    "${SCTL[@]}" stop "${NOMBRE}.timer" 2>/dev/null || true
    "${SCTL[@]}" disable "${NOMBRE}.timer" 2>/dev/null || true
    rm -f "$TMR_FILE" "$SVC_FILE"
    "${SCTL[@]}" daemon-reload
    summit_ok "Tarea $NOMBRE quitada. Las copias ya hechas siguen en $CFG_CARPETA_COPIAS."
    exit 0
fi

EXISTE=0
[[ -f "$TMR_FILE" && -f "$SVC_FILE" ]] && EXISTE=1
REGISTRAR=1
if [[ "$PROBAR_AHORA" -eq 1 && "$EXISTE" -eq 1 && "$HORA_DADA" -eq 0 ]]; then
    REGISTRAR=0
fi

if [[ "$REGISTRAR" -eq 1 ]]; then
    [[ "$COMO_USUARIO" -eq 0 ]] && assert_summit_admin 'programar la copia diaria del sistema'
    mkdir -p "$UNIT_DIR"
    SCRIPT_COPIA="$SCRIPT_DIR/copia-de-seguridad.sh"
    EXEC_LINE="$SCRIPT_COPIA"
    [[ -n "$CFG_RUTA_CONFIG" ]] && EXEC_LINE="$SCRIPT_COPIA --config \"$CFG_RUTA_CONFIG\""

    cat > "$SVC_FILE" <<EOF
[Unit]
Description=Copia de seguridad cifrada de SUMMIT

[Service]
Type=oneshot
TimeoutStartSec=3h
ExecStart=${EXEC_LINE}
SuccessExitStatus=0 2
EOF

    cat > "$TMR_FILE" <<EOF
[Unit]
Description=Copia de seguridad diaria de SUMMIT (${HORA})

[Timer]
OnCalendar=*-*-* ${HORA}:00
Persistent=true

[Install]
WantedBy=timers.target
EOF

    "${SCTL[@]}" daemon-reload
    "${SCTL[@]}" enable --now "${NOMBRE}.timer" >/dev/null
    QUIEN='root (sistema)'
    [[ "$COMO_USUARIO" -eq 1 ]] && QUIEN="$(id -un) (usuario)"
    summit_ok "Copia programada todos los días a las $HORA (timer ${NOMBRE}.timer, corre como $QUIEN)."
fi

CODIGO=0
if [[ "$PROBAR_AHORA" -eq 1 ]]; then
    printf 'Corriendo la copia ahora (puede tardar unos minutos)...\n'
    RC_SVC=0
    "${SCTL[@]}" start "${NOMBRE}.service" || RC_SVC=$?
    EXEC_STATUS="$("${SCTL[@]}" show -p ExecMainStatus --value "${NOMBRE}.service" 2>/dev/null || echo "$RC_SVC")"
    case "$EXEC_STATUS" in
        0)
            summit_ok 'Resultado: copia hecha.'
            CODIGO=0
            ;;
        2)
            summit_aviso 'Resultado: copia hecha, con avisos (ver el registro abajo).'
            CODIGO=2
            ;;
        *)
            summit_error "Resultado: la copia FALLÓ (código $EXEC_STATUS). Detalle en el registro:"
            CODIGO=1
            ;;
    esac
    REGISTRO="$CFG_CARPETA_REGISTROS/copias.log"
    if [[ -f "$REGISTRO" ]]; then
        printf '%s\n' "--- Últimas líneas de $REGISTRO"
        tail -n 12 "$REGISTRO"
    fi
fi
exit "$CODIGO"
