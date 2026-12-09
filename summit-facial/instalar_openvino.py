"""Instala OpenVINO (el motor de Intel que corre face-reidentification-retail-0095) en el entorno de summit-facial, y
le saca todo lo que no hace falta para correr un modelo en el procesador.

    .venv\\Scripts\\python instalar_openvino.py

- Va sin dependencias (pip --no-deps): numpy ya está en requirements.txt, y así no trae openvino-telemetry.
- El paquete completo pesa unos 248 MB; recortado quedan unos 69 MB: el motor (openvino.dll), el módulo del procesador
  (openvino_intel_cpu_plugin.dll), el lector de su formato (openvino_ir_frontend.dll), las DLL de hilos (tbb) y los
  archivos de Python. Se borran los módulos de placa de video y NPU, los lectores de otros formatos (ONNX, TensorFlow,
  PyTorch, PaddlePaddle, JAX, GGUF), las .lib y las cabeceras de C++.
- Con el paquete recortado da los mismos vectores que con el completo (comparacion-modelos-faciales, openvino_minimo.py:
  similitud mínima 0,9999998 en 300 fotos).
- Se puede correr de nuevo: si ya está la versión, solo vuelve a recortar y a comprobar.
"""
import importlib.util
import shutil
import subprocess
import sys
from pathlib import Path

VERSION = "2026.4.1"
NECESARIAS = {"openvino.dll", "openvino_intel_cpu_plugin.dll", "openvino_ir_frontend.dll", "tbb12.dll",
              "tbbmalloc.dll", "tbbbind_2_5.dll"}
CARPETAS_SOBRANTES = ("include", "tools")


def instalada() -> str | None:
    try:
        from importlib.metadata import version
        return version("openvino")
    except Exception:
        return None


def carpeta_paquete() -> Path:
    spec = importlib.util.find_spec("openvino")
    if spec is None or not spec.submodule_search_locations:
        raise SystemExit("ERROR: openvino no quedó instalado")
    return Path(list(spec.submodule_search_locations)[0])


def recortar(paquete: Path) -> int:
    libs = paquete / "libs"
    faltan = NECESARIAS - {f.name for f in libs.iterdir()}
    if faltan:
        raise SystemExit(f"ERROR: al paquete le faltan {', '.join(sorted(faltan))}: reinstalalo")
    liberado = 0
    for f in libs.iterdir():
        if f.is_file() and f.name not in NECESARIAS:
            liberado += f.stat().st_size
            f.unlink()
    for nombre in CARPETAS_SOBRANTES:
        carpeta = paquete / nombre
        if carpeta.is_dir():
            liberado += sum(f.stat().st_size for f in carpeta.rglob("*") if f.is_file())
            shutil.rmtree(carpeta)
    return liberado


def main():
    if instalada() != VERSION:
        print(f"Instalando openvino {VERSION} (sin dependencias)...")
        subprocess.run([sys.executable, "-m", "pip", "install", "--disable-pip-version-check", "-q", "--no-deps",
                        f"openvino=={VERSION}"], check=True)
    paquete = carpeta_paquete()
    liberado = recortar(paquete)
    tamano = sum(f.stat().st_size for f in paquete.rglob("*") if f.is_file())
    print(f"Recortado: se borraron {liberado / 2 ** 20:.0f} MB; quedan {tamano / 2 ** 20:.0f} MB")
    # Que el paquete ya recortado arranque y vea el procesador (en un proceso nuevo, que lo carga desde cero)
    r = subprocess.run([sys.executable, "-c", "import openvino as ov; print(ov.Core().available_devices)"],
                       capture_output=True, text=True)
    if r.returncode or "CPU" not in r.stdout:
        print(r.stdout, r.stderr)
        raise SystemExit("ERROR: OpenVINO no arranca después del recorte")
    print(f"OK              openvino {VERSION}  [Apache 2.0]  dispositivos: {r.stdout.strip()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
