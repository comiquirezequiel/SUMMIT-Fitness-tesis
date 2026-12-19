#!/usr/bin/env bash
# Instala (o actualiza) el ingreso por reconocimiento facial en Linux (summit-facial).

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/comun.sh"

uso() {
    cat <<'EOF'
Uso: instalar-facial.sh [opciones]

1. Copia summit-facial a /opt/summit/facial, crea su .venv de Python >= 3.12,
   instala dependencias y OpenVINO 2026.4.1, y descarga los modelos verificados.
2. Genera FACIAL_TOKEN y FACIAL_CLAVE en app/config/application.properties si faltan.
3. Crea config.local.json con permisos solo para root y el usuario de la cámara.
4. Crea el servicio systemd summit-camara.service (grupo video) y configura
   FACIAL_CARPETA_SERVICIO para que el botón de la cámara del panel pueda abrirlo.

Opciones:
  --usuario NOMBRE   Usuario de Linux que corre el servicio de cámara (por defecto el usuario de sudo)
  --codigo RUTA      Carpeta del código de SUMMIT (por defecto /opt/summit/codigo)
  --actualizar       Solo actualiza el programa, dependencias y modelos, y reinicia el servicio
  --quitar           Detiene y quita el servicio summit-camara (no borra claves ni vectores)
  --config RUTA      Archivo summit.conf
  -h, --help         Muestra esta ayuda
EOF
}

USUARIO=''
CODIGO=''
ACTUALIZAR=0
QUITAR=0
CONFIG=''

while [[ $# -gt 0 ]]; do
    case "$1" in
        --usuario)    USUARIO="${2:-}"; shift 2 ;;
        --codigo)     CODIGO="${2:-}"; shift 2 ;;
        --actualizar) ACTUALIZAR=1; shift ;;
        --quitar)     QUITAR=1; shift ;;
        --config)     CONFIG="${2:-}"; shift 2 ;;
        -h|--help)    uso; exit 0 ;;
        *)            summit_die "Opción desconocida: $1 (usá --help)" ;;
    esac
done

ARCHIVOS_FACIAL=(
    servicio.py enrolar.py prototipo.py calibracion.py benchmark.py
    descargar_modelos.py instalar_openvino.py requirements.txt README.md
)

get_python_sistema() {
    local cand ruta
    for cand in python3.12 python3.13 python3; do
        command -v "$cand" >/dev/null 2>&1 || continue
        ruta="$("$cand" -c 'import sys; print(sys.executable if sys.version_info >= (3, 12) else "")' 2>/dev/null || true)"
        if [[ -n "$ruta" && -x "$ruta" ]]; then
            printf '%s\n' "$ruta"
            return 0
        fi
    done
    return 1
}

copy_summit_facial() {
    local origen="$1"
    local destino="$2"
    local archivo
    for archivo in "${ARCHIVOS_FACIAL[@]}"; do
        [[ -f "$origen/$archivo" ]] && cp -f "$origen/$archivo" "$destino/"
    done
    rm -rf "$destino/facial"
    mkdir -p "$destino/facial"
    cp -f "$origen/facial/"*.py "$destino/facial/"
    mkdir -p "$destino/modelos"
    if compgen -G "$origen/modelos/LICENSE-*.txt" >/dev/null; then
        cp -f "$origen/modelos/LICENSE-"*.txt "$destino/modelos/"
    fi
}

install_openvino_linux() {
    local py_venv="$1"
    local version='2026.4.1'
    local actual
    actual="$("$py_venv" -c 'from importlib.metadata import version; print(version("openvino"))' 2>/dev/null || true)"
    if [[ "$actual" != "$version" ]]; then
        "$py_venv" -m pip install --disable-pip-version-check -q --no-deps "openvino==$version"
    fi
    if ! "$py_venv" -c 'import openvino as ov; devs = ov.Core().available_devices; assert "CPU" in devs, devs' >/dev/null 2>&1; then
        summit_die 'OpenVINO no pudo inicializar el dispositivo CPU en Linux.'
    fi
}

enable_arranque_desde_panel() {
    local destino="$1"
    local ruta_app
    ruta_app="$(get_summit_ruta_config_app)"
    local cambio=0
    if [[ "$(get_summit_propiedad "$ruta_app" 'FACIAL_CARPETA_SERVICIO')" != "$destino" ]]; then
        set_summit_propiedad "$ruta_app" 'FACIAL_CARPETA_SERVICIO' "$destino"
        cambio=1
    fi
    if id summit-backend >/dev/null 2>&1; then
        usermod -aG video summit-backend 2>/dev/null || true
    fi
    printf '%s\n' "$cambio"
}

assert_summit_admin 'instalar el ingreso facial'
read_summit_config "$CONFIG"
start_summit_registro "$CFG_CARPETA_REGISTROS" 'facial.log'
SERVICIO_CAMARA="$CFG_TAREA_CAMARA"
DESTINO="$CFG_CARPETA_FACIAL"

if [[ "$QUITAR" -eq 1 ]]; then
    UNIT="/etc/systemd/system/${SERVICIO_CAMARA}.service"
    if [[ -f "$UNIT" ]] || systemctl list-unit-files "${SERVICIO_CAMARA}.service" 2>/dev/null | grep -q "^${SERVICIO_CAMARA}\.service"; then
        systemctl stop "${SERVICIO_CAMARA}.service" 2>/dev/null || true
        systemctl disable "${SERVICIO_CAMARA}.service" 2>/dev/null || true
        rm -f "$UNIT"
        systemctl daemon-reload
        write_summit_registro "Servicio $SERVICIO_CAMARA quitado: la cámara ya no arranca sola." 'OK'
    else
        write_summit_registro "No hay ningún servicio $SERVICIO_CAMARA para quitar."
    fi
    write_summit_registro 'Las claves y los vectores siguen en SUMMIT: para apagar el ingreso facial del todo, borrá FACIAL_TOKEN y FACIAL_CLAVE de app/config/application.properties y reiniciá el backend.'
    exit 0
fi

MODO='instalación'
[[ "$ACTUALIZAR" -eq 1 ]] && MODO='actualización'
write_summit_registro "=== Ingreso facial: $MODO"

if [[ -z "$CODIGO" ]]; then
    ARRIBA="$(dirname "$SCRIPT_DIR")"
    RAIZ_REPO="$(dirname "$ARRIBA")"
    if [[ -f "$ARRIBA/summit-facial/servicio.py" ]]; then
        CODIGO="$ARRIBA"
    elif [[ -f "$RAIZ_REPO/summit-facial/servicio.py" ]]; then
        CODIGO="$RAIZ_REPO"
    else
        CODIGO="$CFG_RAIZ/codigo"
    fi
fi
ORIGEN="$CODIGO/summit-facial"
[[ -f "$ORIGEN/servicio.py" ]] || { write_summit_registro "ERROR: No encontré summit-facial en $ORIGEN." 'ERROR'; exit 1; }

PYTHON_SYS="$(get_python_sistema || true)"
[[ -n "$PYTHON_SYS" ]] || { write_summit_registro 'ERROR: No encontré Python 3.12 o superior. Instalalo con: sudo apt install python3.12 python3.12-venv' 'ERROR'; exit 1; }
write_summit_registro "Python: $PYTHON_SYS"

mkdir -p "$DESTINO"
if systemctl is-active --quiet "${SERVICIO_CAMARA}.service" 2>/dev/null; then
    write_summit_registro 'Deteniendo el servicio de la cámara para actualizarlo...'
    systemctl stop "${SERVICIO_CAMARA}.service"
fi

copy_summit_facial "$ORIGEN" "$DESTINO"
write_summit_registro "Programa copiado en $DESTINO." 'OK'

VENV="$DESTINO/.venv"
PY_VENV="$VENV/bin/python"
if [[ ! -x "$PY_VENV" ]]; then
    write_summit_registro 'Creando el entorno de Python...'
    "$PYTHON_SYS" -m venv "$VENV"
fi

write_summit_registro 'Instalando las dependencias (versiones fijas de requirements.txt)...'
(cd "$DESTINO" && "$PY_VENV" -m pip install --disable-pip-version-check -q -r "$DESTINO/requirements.txt")
write_summit_registro 'Instalando OpenVINO (el motor del modelo de Intel)...'
(cd "$DESTINO" && install_openvino_linux "$PY_VENV")
write_summit_registro 'Descargando y verificando los modelos (OpenCV Zoo e Intel)...'
(cd "$DESTINO" && "$PY_VENV" descargar_modelos.py)
write_summit_registro 'Dependencias y modelos listos.' 'OK'

if [[ "$ACTUALIZAR" -eq 0 ]]; then
    RUTA_APP="$(get_summit_ruta_config_app)"
    RES_CLAVES="$(initialize_summit_claves_faciales "$RUTA_APP")"
    CLAVES_NUEVAS="${RES_CLAVES%%$'\t'*}"
    FACIAL_TOKEN="${RES_CLAVES#*$'\t'}"
    if [[ "$CLAVES_NUEVAS" -eq 1 ]]; then
        write_summit_registro "Claves del ingreso facial generadas en $RUTA_APP." 'OK'
    else
        write_summit_registro 'Las claves del ingreso facial ya estaban: no se tocaron.'
    fi

    if [[ -z "$USUARIO" ]]; then
        USUARIO="${SUDO_USER:-$(id -un)}"
    fi
    id "$USUARIO" >/dev/null 2>&1 || { write_summit_registro "ERROR: No existe el usuario de Linux $USUARIO." 'ERROR'; exit 1; }
    write_summit_registro "Usuario del servicio de cámara: $USUARIO"
    usermod -aG video "$USUARIO" 2>/dev/null || true

    # Grupo compartido para que tanto el usuario de cámara como summit-backend (si el botón lo arranca) accedan a datos/logs/config
    GRUPO_CAMARA="$USUARIO"
    SUPP_GROUPS='video'
    REINICIAR_POR_GRUPO=0
    if id summit-backend >/dev/null 2>&1; then
        getent group summit-facial >/dev/null 2>&1 || groupadd --system summit-facial
        usermod -aG summit-facial "$USUARIO"
        if ! id -nG summit-backend 2>/dev/null | tr ' ' '\n' | grep -qx 'summit-facial'; then
            REINICIAR_POR_GRUPO=1
        fi
        usermod -aG summit-facial summit-backend
        GRUPO_CAMARA='summit-facial'
        SUPP_GROUPS='video summit-facial'
    fi

    chown -R "root:$GRUPO_CAMARA" "$DESTINO"
    chmod -R u=rwX,g=rX,o= "$DESTINO"
    for carpeta in datos logs; do
        mkdir -p "$DESTINO/$carpeta"
        chown -R "root:$GRUPO_CAMARA" "$DESTINO/$carpeta"
        chmod -R u=rwX,g=rwX,o= "$DESTINO/$carpeta"
        chmod 2770 "$DESTINO/$carpeta"
    done

    RUTA_JSON="$DESTINO/config.local.json"
    (
        umask 077
        [[ -f "$RUTA_JSON" ]] || : > "$RUTA_JSON"
    )
    python3 -c '
import json, os, sys
url, tok, dst = sys.argv[1], sys.argv[2], sys.argv[3]
cfg = {}
if os.path.exists(dst) and os.path.getsize(dst) > 0:
    try:
        with open(dst, "r", encoding="utf-8") as f:
            cfg = json.load(f)
    except Exception:
        cfg = {}
cfg["summit_url"] = url
cfg["summit_token"] = tok
# En Linux no existen msmf ni dshow (son exclusivos de Windows): usar "auto" (V4L2 / CAP_ANY)
if cfg.get("backend_camara") in (None, "", "msmf", "dshow"):
    cfg["backend_camara"] = "auto"
with open(dst, "w", encoding="utf-8", newline="\n") as f:
    json.dump(cfg, f, indent=2)
    f.write("\n")
' "${CFG_URL_BACKEND%/}" "$FACIAL_TOKEN" "$RUTA_JSON"
    chown "root:$GRUPO_CAMARA" "$RUTA_JSON"
    chmod 640 "$RUTA_JSON"
    write_summit_registro "Configuración y token guardados en $RUTA_JSON (grupo $GRUPO_CAMARA, backend_camara=auto)." 'OK'

    UNIT_CAMARA="/etc/systemd/system/${SERVICIO_CAMARA}.service"
    cat > "$UNIT_CAMARA" <<EOF
[Unit]
Description=Servicio de la cámara del ingreso facial de SUMMIT (summit-facial)
After=network.target ${CFG_SERVICIO_BACKEND}.service

[Service]
Type=simple
User=${USUARIO}
SupplementaryGroups=${SUPP_GROUPS}
WorkingDirectory=${DESTINO}
ExecStart=${PY_VENV} servicio.py --registro ${DESTINO}/logs/camara.log
Restart=always
RestartSec=10

[Install]
WantedBy=multi-user.target
EOF
    chmod 644 "$UNIT_CAMARA"
    systemctl daemon-reload
    systemctl enable "${SERVICIO_CAMARA}.service" >/dev/null
    write_summit_registro "Servicio ${SERVICIO_CAMARA}.service creado y habilitado (usuario $USUARIO)." 'OK'

    CAMBIO_PANEL="$(enable_arranque_desde_panel "$DESTINO")"
    if [[ "$CLAVES_NUEVAS" -eq 1 || "$CAMBIO_PANEL" -eq 1 || "$REINICIAR_POR_GRUPO" -eq 1 ]]; then
        if systemctl list-unit-files "${CFG_SERVICIO_BACKEND}.service" 2>/dev/null | grep -q "^${CFG_SERVICIO_BACKEND}\.service"; then
            write_summit_registro "Reiniciando $CFG_SERVICIO_BACKEND para que tome la configuración del ingreso facial..."
            systemctl restart "${CFG_SERVICIO_BACKEND}.service"
        else
            write_summit_registro "No encontré el servicio $CFG_SERVICIO_BACKEND: reinicialo cuando esté instalado para que tome las claves." 'AVISO'
        fi
    fi
elif systemctl list-unit-files "${SERVICIO_CAMARA}.service" 2>/dev/null | grep -q "^${SERVICIO_CAMARA}\.service"; then
    CAMBIO_PANEL="$(enable_arranque_desde_panel "$DESTINO")"
    if [[ "$CAMBIO_PANEL" -eq 1 ]] && systemctl list-unit-files "${CFG_SERVICIO_BACKEND}.service" 2>/dev/null | grep -q "^${CFG_SERVICIO_BACKEND}\.service"; then
        write_summit_registro "Reiniciando $CFG_SERVICIO_BACKEND para que tome la configuración del ingreso facial..."
        systemctl restart "${CFG_SERVICIO_BACKEND}.service"
    fi
fi

if systemctl list-unit-files "${SERVICIO_CAMARA}.service" 2>/dev/null | grep -q "^${SERVICIO_CAMARA}\.service"; then
    systemctl restart "${SERVICIO_CAMARA}.service"
    write_summit_registro 'Servicio de la cámara arrancado: en Control de acceso el botón de la cámara tiene que ponerse verde ("Cámara prendida") en unos segundos.' 'OK'
fi
write_summit_registro "Listo. Lo que hace el servicio queda en $DESTINO/logs/camara.log. El alta facial se hace desde la ficha del socio." 'OK'
