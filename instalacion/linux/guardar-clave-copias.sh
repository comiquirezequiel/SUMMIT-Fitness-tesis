#!/usr/bin/env bash
# Guarda la clave con la que se cifran las copias de seguridad de SUMMIT.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: guardar-clave-copias.sh [opciones]

Por defecto genera una clave al azar fácil de anotar (6 grupos de 4 letras y números),
la muestra UNA vez y pide escribirla de nuevo para confirmar que quedó anotada.
Queda guardada en config/secretos-copias.dat, cifrada localmente.

MUY IMPORTANTE: anotala en papel y guardala FUERA de la PC. Sin esta clave, ninguna copia
se puede abrir.

Opciones:
  --config RUTA      Archivo summit.conf
  --escribir         Elegir la clave a mano (16 caracteres o más, sin ñ ni acentos)
  --cambiar          Reemplazar una clave ya guardada
  --mostrar          Muestra la clave guardada para volver a anotarla
  --clave CLAVE      Para automatización/pruebas: la clave ya dada, sin preguntas
  -h, --help         Muestra esta ayuda
EOF
}

CONFIG=''
ESCRIBIR=0
CAMBIAR=0
MOSTRAR=0
CLAVE_ARG=''
TIENE_CLAVE_ARG=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --config)   CONFIG="${2:-}"; shift 2 ;;
        --escribir) ESCRIBIR=1; shift ;;
        --cambiar)  CAMBIAR=1; shift ;;
        --mostrar)  MOSTRAR=1; shift ;;
        --clave)    CLAVE_ARG="${2:-}"; TIENE_CLAVE_ARG=1; shift 2 ;;
        -h|--help)  uso; exit 0 ;;
        *)          summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

read_summit_config "$CONFIG"
if ! test_summit_admin; then
    summit_aviso 'Aviso: no se está ejecutando como root. El archivo de claves queda accesible para tu usuario.'
fi

read_summit_secretos "$CFG_ARCHIVO_SECRETOS"
ANTERIOR="${SUMMIT_SECRETOS[ClaveCifrado]:-}"

if [[ "$MOSTRAR" -eq 1 ]]; then
    [[ -n "$ANTERIOR" ]] || summit_die 'Todavía no hay una clave guardada.'
    printf '\n'
    summit_aviso '  Clave de las copias de SUMMIT:'
    printf '      %s%s%s\n\n' "$_C_BLANCO" "$ANTERIOR" "$_C_RESET"
    printf '  Anotala y guardala fuera de la PC.\n'
    exit 0
fi

if [[ -n "$ANTERIOR" && "$CAMBIAR" -eq 0 ]]; then
    summit_aviso 'Ya hay una clave de cifrado guardada. Para verla: --mostrar. Para reemplazarla: --cambiar.'
    exit 0
fi
if [[ -n "$ANTERIOR" ]]; then
    summit_aviso 'Vas a cambiar la clave. Las copias que YA existen se siguen abriendo con la clave ANTERIOR: no tires esa anotación'
    summit_aviso 'hasta que se borren todas las copias viejas (en la PC y en el destino externo).'
fi

CLAVE=''
if [[ "$TIENE_CLAVE_ARG" -eq 1 ]]; then
    CLAVE="$CLAVE_ARG"
    if PROBLEMA="$(test_summit_clave_cifrado "$CLAVE")"; then
        summit_die "La clave $PROBLEMA."
    fi
elif [[ "$ESCRIBIR" -eq 1 ]]; then
    while true; do
        read -r -s -p 'Escribí la clave nueva (16 caracteres o más, sin ñ ni acentos): ' CLAVE
        printf '\n'
        if PROBLEMA="$(test_summit_clave_cifrado "$CLAVE")"; then
            summit_aviso "La clave $PROBLEMA. Probá de nuevo."
            continue
        fi
        read -r -s -p 'Escribila otra vez: ' REPETIDA
        printf '\n'
        if [[ "$REPETIDA" != "$CLAVE" ]]; then
            summit_aviso 'No coinciden. Probá de nuevo.'
            continue
        fi
        break
    done
else
    CLAVE="$(new_summit_clave_anotable 6)"
    printf '\n'
    summit_aviso '  Clave de las copias de SUMMIT (anotala tal cual, con los guiones y en mayúsculas):'
    printf '\n'
    printf '      %s%s%s\n' "$_C_BLANCO" "$CLAVE" "$_C_RESET"
    printf '\n'
    summit_aviso '  Guardá el papel FUERA de esta PC. Sin esta clave, ninguna copia se puede abrir.'
    printf '\n'
    while true; do
        read -r -p 'Para confirmar que la anotaste, escribila acá: ' REPETIDA
        REPETIDA="$(_summit_trim "$REPETIDA")"
        if [[ "$REPETIDA" == "$CLAVE" ]]; then
            break
        fi
        if [[ "${REPETIDA^^}" == "${CLAVE^^}" ]]; then
            summit_aviso 'Casi: va toda en MAYÚSCULAS, como aparece arriba.'
            continue
        fi
        summit_aviso 'No coincide. Revisá lo que anotaste (0 y O, 1 e I no se usan: no hay forma de confundirlas).'
    done
    clear 2>/dev/null || true
fi

SUMMIT_SECRETOS['ClaveCifrado']="$CLAVE"
save_summit_secretos "$CFG_ARCHIVO_SECRETOS"
summit_ok "Clave guardada (cifrada) en $CFG_ARCHIVO_SECRETOS."
printf 'Recordá: el papel con la clave va fuera de la PC. La próxima copia ya la usa.\n'
