#!/usr/bin/env bash
# Atajo para hacer una copia de seguridad de SUMMIT en este momento (pide sudo y espera Enter).
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec "$SCRIPT_DIR/copia-de-seguridad.sh" --elevar --pausa "$@"
