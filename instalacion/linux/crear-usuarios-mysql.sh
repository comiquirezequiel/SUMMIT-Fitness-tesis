#!/usr/bin/env bash
# Crea la base de SUMMIT y dos usuarios de MySQL con permisos mínimos: uno para la aplicación y otro para las copias.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: crear-usuarios-mysql.sh [opciones]

Crea la base summit_fitness_db (utf8mb4) y los usuarios:
  summit_app@localhost     datos + estructura de Hibernate/Flyway (sin DROP)
  summit_copias@localhost  solo lectura para mysqldump

Opciones:
  --config RUTA             Archivo summit.conf
  --usuario-app NOMBRE      Usuario de la aplicación (por defecto summit_app)
  --usuario-copias NOMBRE   Usuario de copias (por defecto summit_copias)
  --solo Ambos|App|Copias   Crear o actualizar uno solo (por defecto Ambos)
  --archivo-config-app RUTA application.properties privado del backend
  --mostrar-claves          Muestra las contraseñas generadas en pantalla
  --usuario-admin NOMBRE    Usuario administrador de MySQL (si no se da, se pregunta)
  --clave-admin CLAVE       Contraseña del administrador de MySQL (evitar en producción)
  -h, --help                Muestra esta ayuda
EOF
}

CONFIG=''
USUARIO_APP='summit_app'
USUARIO_COPIAS='summit_copias'
SOLO='Ambos'
ARCHIVO_CONFIG_APP=''
MOSTRAR_CLAVES=0
USUARIO_ADMIN=''
CLAVE_ADMIN=''
TIENE_CLAVE_ADMIN=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --config)             CONFIG="${2:-}"; shift 2 ;;
        --usuario-app)        USUARIO_APP="${2:-}"; shift 2 ;;
        --usuario-copias)     USUARIO_COPIAS="${2:-}"; shift 2 ;;
        --solo)               SOLO="${2:-}"; shift 2 ;;
        --archivo-config-app) ARCHIVO_CONFIG_APP="${2:-}"; shift 2 ;;
        --mostrar-claves)     MOSTRAR_CLAVES=1; shift ;;
        --usuario-admin)      USUARIO_ADMIN="${2:-}"; shift 2 ;;
        --clave-admin)        CLAVE_ADMIN="${2:-}"; TIENE_CLAVE_ADMIN=1; shift 2 ;;
        -h|--help)            uso; exit 0 ;;
        *)                    summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

[[ "$USUARIO_APP" =~ ^[A-Za-z0-9_]{1,32}$ ]] || summit_die "Usuario app inválido: $USUARIO_APP"
[[ "$USUARIO_COPIAS" =~ ^[A-Za-z0-9_]{1,32}$ ]] || summit_die "Usuario copias inválido: $USUARIO_COPIAS"
case "$SOLO" in
    Ambos|App|Copias) ;;
    *) summit_die "Valor inválido para --solo: $SOLO (usá Ambos, App o Copias)" ;;
esac

TRABAJO=''
OPCIONES=''
cleanup() {
    remove_summit_archivo "$OPCIONES"
    [[ -n "$TRABAJO" && -d "$TRABAJO" ]] && rm -rf "$TRABAJO"
}
trap cleanup EXIT

read_summit_config "$CONFIG"
assert_summit_nombre_base "$CFG_BASE"
[[ -z "$ARCHIVO_CONFIG_APP" ]] && ARCHIVO_CONFIG_APP="$CFG_RAIZ/app/config/application.properties"

if ! test_summit_admin; then
    summit_aviso 'Aviso: no se está ejecutando como root. Los archivos con claves quedan accesibles para tu usuario.'
fi

get_summit_mysql_bin mysql >/dev/null || summit_die "No encontré mysql en $CFG_MYSQL_BIN ni en el PATH."

if [[ -z "$USUARIO_ADMIN" ]]; then
    printf '\n'
    printf 'Hace falta el usuario administrador de MySQL (el que elegiste al instalarlo). No se guarda en ningún lado.\n'
    read -r -p 'Usuario administrador de MySQL [root]: ' USUARIO_ADMIN
    [[ -z "$USUARIO_ADMIN" ]] && USUARIO_ADMIN='root'
fi
if [[ "$TIENE_CLAVE_ADMIN" -eq 0 ]]; then
    read -r -s -p "Contraseña de $USUARIO_ADMIN: " CLAVE_ADMIN
    printf '\n'
fi

TRABAJO="$(mktemp -d "/tmp/summit-usuarios-XXXXXX")"
chmod 700 "$TRABAJO"
OPCIONES="$(new_summit_opciones_mysql "$TRABAJO" "$USUARIO_ADMIN" "$CLAVE_ADMIN" "$CFG_MYSQL_SERVIDOR" "$CFG_MYSQL_PUERTO")"
CLAVE_ADMIN=''

QUIEN="$(invoke_summit_mysql "$OPCIONES" 'SELECT CURRENT_USER(), VERSION()' | head -n 1)"
CUR_U="${QUIEN%%$'\t'*}"
VER_M="${QUIEN#*$'\t'}"
printf 'Conectado a MySQL %s como %s.\n' "$VER_M" "$CUR_U"

BASE_ESC="${CFG_BASE//\`/\`\`}"
SQL_SCRIPT="CREATE DATABASE IF NOT EXISTS \`$BASE_ESC\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"$'\n'
CLAVE_APP=''
CLAVE_COPIAS=''

if [[ "$SOLO" != 'Copias' ]]; then
    CLAVE_APP="$(new_summit_clave_interna 32)"
    SQL_SCRIPT+="CREATE USER IF NOT EXISTS '$USUARIO_APP'@'localhost' IDENTIFIED BY '$CLAVE_APP';"$'\n'
    SQL_SCRIPT+="ALTER USER '$USUARIO_APP'@'localhost' IDENTIFIED BY '$CLAVE_APP';"$'\n'
    SQL_SCRIPT+="GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON \`$BASE_ESC\`.* TO '$USUARIO_APP'@'localhost';"$'\n'
fi
if [[ "$SOLO" != 'App' ]]; then
    CLAVE_COPIAS="$(new_summit_clave_interna 32)"
    SQL_SCRIPT+="CREATE USER IF NOT EXISTS '$USUARIO_COPIAS'@'localhost' IDENTIFIED BY '$CLAVE_COPIAS';"$'\n'
    SQL_SCRIPT+="ALTER USER '$USUARIO_COPIAS'@'localhost' IDENTIFIED BY '$CLAVE_COPIAS';"$'\n'
    SQL_SCRIPT+="GRANT SELECT, SHOW VIEW, TRIGGER, EVENT ON \`$BASE_ESC\`.* TO '$USUARIO_COPIAS'@'localhost';"$'\n'
    SQL_SCRIPT+="GRANT SHOW_ROUTINE ON *.* TO '$USUARIO_COPIAS'@'localhost';"$'\n'
fi

# Por entrada estándar: las contraseñas nuevas no quedan en la línea de comandos
invoke_summit_mysql "$OPCIONES" '' '' '' "$SQL_SCRIPT" >/dev/null
summit_ok "Base $CFG_BASE lista."

if [[ -n "$CLAVE_APP" ]]; then
    ADMIN_NUEVA="$(initialize_summit_config_app "$ARCHIVO_CONFIG_APP" "$CFG_RAIZ")"
    set_summit_propiedad "$ARCHIVO_CONFIG_APP" 'DB_USERNAME' "$USUARIO_APP"
    set_summit_propiedad "$ARCHIVO_CONFIG_APP" 'DB_PASSWORD' "$CLAVE_APP"
    summit_ok "Usuario $USUARIO_APP listo; su contraseña quedó en $ARCHIVO_CONFIG_APP."
    if [[ -n "$ADMIN_NUEVA" ]]; then
        summit_aviso "Se creó $ARCHIVO_CONFIG_APP con una contraseña inicial para el admin: $ADMIN_NUEVA (la vas a cambiar al entrar)."
    fi
    printf 'Si el backend ya estaba funcionando, reinicialo para que use el usuario nuevo: sudo systemctl restart %s\n' "$CFG_SERVICIO_BACKEND"
fi
if [[ -n "$CLAVE_COPIAS" ]]; then
    read_summit_secretos "$CFG_ARCHIVO_SECRETOS"
    SUMMIT_SECRETOS['MysqlUsuario']="$USUARIO_COPIAS"
    SUMMIT_SECRETOS['MysqlClave']="$CLAVE_COPIAS"
    save_summit_secretos "$CFG_ARCHIVO_SECRETOS"
    summit_ok "Usuario $USUARIO_COPIAS listo; su contraseña quedó cifrada en $CFG_ARCHIVO_SECRETOS."
fi
if [[ "$MOSTRAR_CLAVES" -eq 1 ]]; then
    [[ -n "$CLAVE_APP" ]]    && printf '  %s : %s\n' "$USUARIO_APP" "$CLAVE_APP"
    [[ -n "$CLAVE_COPIAS" ]] && printf '  %s : %s\n' "$USUARIO_COPIAS" "$CLAVE_COPIAS"
fi
