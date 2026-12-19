#!/usr/bin/env bash
# Simulacro de restauración: elegir una copia, restaurarla en una base de PRUEBA, verificarla y borrar lo de prueba.
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec "$SCRIPT_DIR/restaurar-copia.sh" --borrar-al-terminar --elevar --pausa "$@"
