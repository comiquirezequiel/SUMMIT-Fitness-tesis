#!/usr/bin/env bash
# Compila SUMMIT (frontend y backend) y deja la versión lista para instalar.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: compilar.sh [opciones]

1. Frontend: npm ci y npm run build (carpeta summit-frontend/dist).
2. Backend: ./mvnw package (un solo archivo summit-backend.jar con todo adentro).
3. Copia el resultado a <Salida>/app/summit-backend.jar y <Salida>/web, y anota la versión en <Salida>/app/version.txt.

Opciones:
  --codigo RUTA      Carpeta del código (por defecto busca arriba del script, o /opt/summit/codigo)
  --salida RUTA      Dónde dejar app/summit-backend.jar y web/ (por defecto /opt/summit)
  --solo-backend     Compila solo el backend
  --solo-frontend    Compila solo el frontend
  -h, --help         Muestra esta ayuda
EOF
}

CODIGO=''
SALIDA='/opt/summit'
SOLO_BACKEND=0
SOLO_FRONTEND=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --codigo)        CODIGO="${2:-}"; shift 2 ;;
        --salida)        SALIDA="${2:-}"; shift 2 ;;
        --solo-backend)  SOLO_BACKEND=1; shift ;;
        --solo-frontend) SOLO_FRONTEND=1; shift ;;
        -h|--help)       uso; exit 0 ;;
        *)               summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

if [[ "$SOLO_BACKEND" -eq 1 && "$SOLO_FRONTEND" -eq 1 ]]; then
    summit_die 'No podés usar --solo-backend y --solo-frontend a la vez.'
fi

if [[ -z "$CODIGO" ]]; then
    ARRIBA="$(dirname "$SCRIPT_DIR")"
    RAIZ_REPO="$(dirname "$ARRIBA")"
    if [[ -f "$ARRIBA/summit-backend/pom.xml" ]]; then
        CODIGO="$ARRIBA"
    elif [[ -f "$RAIZ_REPO/summit-backend/pom.xml" ]]; then
        CODIGO="$RAIZ_REPO"
    else
        CODIGO='/opt/summit/codigo'
    fi
fi

if [[ ! -f "$CODIGO/summit-backend/pom.xml" ]]; then
    summit_die "No encontré el código de SUMMIT en $CODIGO (tiene que tener summit-backend y summit-frontend). Indicalo con --codigo."
fi
CODIGO="$(readlink -f "$CODIGO")"
summit_info "Código: $CODIGO"

CARPETA_APP="$SALIDA/app"
CARPETA_WEB="$SALIDA/web"
JAR_SALIDA="$CARPETA_APP/summit-backend.jar"

if [[ "$SOLO_FRONTEND" -eq 0 && -f "$JAR_SALIDA" ]]; then
    if command -v fuser >/dev/null 2>&1 && fuser -s "$JAR_SALIDA" 2>/dev/null; then
        summit_die "$JAR_SALIDA está en uso (el backend está funcionando). Para cambiar de versión usá actualizar.sh."
    elif command -v lsof >/dev/null 2>&1 && lsof "$JAR_SALIDA" >/dev/null 2>&1; then
        summit_die "$JAR_SALIDA está en uso (el backend está funcionando). Para cambiar de versión usá actualizar.sh."
    fi
fi

DIST=''
if [[ "$SOLO_BACKEND" -eq 0 ]]; then
    summit_require_cmd npm 'Instalalo con: sudo apt install nodejs npm  (o desde https://nodejs.org).'
    summit_info '--- Frontend: instalando dependencias (npm ci)...'
    (
        cd "$CODIGO/summit-frontend"
        npm ci --no-audit --no-fund
        summit_info '--- Frontend: compilando (npm run build)...'
        npm run build
    )
    DIST="$CODIGO/summit-frontend/dist"
    [[ -f "$DIST/index.html" ]] || summit_die "No se generó $DIST/index.html."
fi

JAR=''
if [[ "$SOLO_FRONTEND" -eq 0 ]]; then
    JAVA_BIN="$(get_summit_java)"
    if [[ -z "${JAVA_HOME:-}" ]]; then
        export JAVA_HOME
        JAVA_HOME="$(dirname "$(dirname "$JAVA_BIN")")"
    fi
    summit_info "--- Backend: compilando con Maven (Java: $JAVA_BIN)..."
    (
        cd "$CODIGO/summit-backend"
        bash ./mvnw -B -q clean package -DskipTests
    )
    JAR="$(find "$CODIGO/summit-backend/target" -maxdepth 1 -type f -name '*.jar' -printf '%s\t%p\n' | sort -rn | head -n 1 | cut -f2-)"
    [[ -n "$JAR" && -f "$JAR" ]] || summit_die 'Maven no generó el .jar del backend.'

    # El .jar no puede llevar adentro la configuración privada de la PC donde se compiló (contraseñas)
    summit_require_cmd python3 "Instalalo con: sudo apt install python3"
    if python3 -c '
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    for n in z.namelist():
        if n.endswith("application-local.properties"):
            sys.exit(1)
' "$JAR"; then
        :
    else
        summit_die 'El .jar quedó con application-local.properties adentro (las contraseñas de la PC donde se compiló). Compilá en una copia del código sin ese archivo, o excluilo en el pom.xml.'
    fi
fi

if [[ "$SOLO_FRONTEND" -eq 0 ]]; then
    mkdir -p "$CARPETA_APP"
    cp -f "$JAR" "$JAR_SALIDA"
    TAM_JAR="$(stat -c '%s' "$JAR_SALIDA")"
    summit_ok "Backend listo: $JAR_SALIDA ($(format_summit_tamano "$TAM_JAR"))"
fi
if [[ "$SOLO_BACKEND" -eq 0 ]]; then
    copy_summit_web "$DIST" "$CARPETA_WEB"
    summit_ok "Frontend listo: $CARPETA_WEB"
fi

EQUIPO="$(hostname -s 2>/dev/null || hostname)"
VERSION="Compilado el $(date '+%Y-%m-%d %H:%M') en $EQUIPO desde $CODIGO"
if command -v git >/dev/null 2>&1; then
    COMMIT="$(git -C "$CODIGO" log -1 --format='%h %ad %s' --date=short 2>/dev/null || true)"
    [[ -n "$COMMIT" ]] && VERSION+=$'\n'"Versión (commit): $COMMIT"
fi
mkdir -p "$CARPETA_APP"
printf '%s\n' "$VERSION" > "$CARPETA_APP/version.txt"
printf '%s\n' "$VERSION"
