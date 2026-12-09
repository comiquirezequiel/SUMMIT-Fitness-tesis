"""Mide en ESTA PC los ms por etapa y la memoria del reconocimiento, y guarda el resultado en resultados/.

    .venv\\Scripts\\python benchmark.py                      (15 s con la webcam)
    .venv\\Scripts\\python benchmark.py --procesadores 4     (usa solo 4 procesadores lógicos, como una i3 de 2 núcleos)
    .venv\\Scripts\\python benchmark.py --sin-camara         (cuadros sintéticos: mide solo el cálculo)

El vector (SFace + Intel) se calcula en todos los cuadros, haya cara o no (sin cara, sobre una cara inventada en el
centro), para tener la medición aunque no haya nadie enfrente: su tiempo no depende de lo que hay en la imagen. La búsqueda se mide contra una galería sintética del
tamaño pedido (por defecto 1.000 socios con 10 vectores cada uno).
"""
import argparse
import os
import sys
import time
from datetime import datetime

import cv2
import numpy as np

from facial import vision
from facial.config import cargar, ruta_de
from facial.sistema import limitar_procesadores, memoria_mb, nombre_cpu, puerto_abierto

SERVICIOS = {"backend SUMMIT": 8080, "frontend SUMMIT": 5173, "MySQL": 3306, "Ollama": 11434}


def main():
    a = argparse.ArgumentParser(description="Benchmark del reconocimiento facial en esta PC.")
    a.add_argument("--segundos", type=float, default=15.0)
    a.add_argument("--sin-camara", action="store_true")
    a.add_argument("--procesadores", type=int, default=0, help="limitar a los primeros N procesadores lógicos")
    a.add_argument("--socios", type=int, default=1000)
    a.add_argument("--plantillas", type=int, default=10, help="vectores por socio en la galería sintética")
    args = a.parse_args()

    cfg = cargar()
    limitado = limitar_procesadores(args.procesadores)
    mem_inicio, _ = memoria_mb()
    cv2.setNumThreads(cfg.hilos_opencv)
    detector = vision.Detector(ruta_de(cfg.modelo_deteccion), cfg)
    reconocedor = vision.Reconocedor.desde_config(cfg)
    rng = np.random.default_rng(0)
    sintetica = rng.standard_normal((args.socios * args.plantillas, vision.DIMENSION)).astype(np.float32)
    sintetica /= np.linalg.norm(sintetica, axis=1, keepdims=True)
    buscador = vision.Buscador({i: sintetica[i * args.plantillas:(i + 1) * args.plantillas]
                                for i in range(args.socios)})
    mem_modelos, _ = memoria_mb()

    tiempos = {k: [] for k in ("lectura", "deteccion", "alineacion", "vector", "busqueda")}
    con_cara, cuadros = 0, 0
    cap = None
    if not args.sin_camara:
        from facial.camara import BACKENDS
        cap = cv2.VideoCapture(cfg.indice_camara, BACKENDS[cfg.backend_camara])
        if not cap.isOpened():
            print("No se pudo abrir la cámara (¿la usa otro programa?). Probá con --sin-camara.")
            return 1
        cap.set(cv2.CAP_PROP_FRAME_WIDTH, cfg.ancho_camara)
        cap.set(cv2.CAP_PROP_FRAME_HEIGHT, cfg.alto_camara)
        for _ in range(10):  # las primeras lecturas son lentas mientras la cámara arranca
            cap.read()

    resolucion = None
    fin = time.perf_counter() + args.segundos
    try:
        while time.perf_counter() < fin:
            t = time.perf_counter()
            if cap is not None:
                ok, cuadro = cap.read()
                if not ok:
                    continue
            else:
                cuadro = rng.integers(0, 256, (cfg.alto_camara, cfg.ancho_camara, 3), dtype=np.uint8)
            tiempos["lectura"].append(ms(t))
            resolucion = f"{cuadro.shape[1]}x{cuadro.shape[0]}"
            cuadros += 1

            t = time.perf_counter()
            caras = detector.detectar(cuadro)
            tiempos["deteccion"].append(ms(t))
            if caras:
                con_cara += 1
                fila = vision.mayor_rostro(caras)
            else:
                fila = cara_inventada(cuadro)
            t = time.perf_counter()
            alineada = reconocedor.alinear(cuadro, fila)
            if caras:
                tiempos["alineacion"].append(ms(t))
            t = time.perf_counter()
            vector = reconocedor.vector(cuadro, fila, alineada)
            tiempos["vector"].append(ms(t))
            t = time.perf_counter()
            buscador.puntajes(vector)
            tiempos["busqueda"].append(ms(t))
    finally:
        if cap is not None:
            cap.release()

    mem_final, mem_pico = memoria_mb()
    informe = armar_informe(args, cfg, limitado, resolucion, cuadros, con_cara, tiempos,
                            (mem_inicio, mem_modelos, mem_final, mem_pico))
    print(informe)
    carpeta = ruta_de("resultados")
    carpeta.mkdir(exist_ok=True)
    nombre = f"benchmark-{datetime.now():%Y-%m-%d_%H-%M-%S}{'-sin-camara' if args.sin_camara else ''}" \
             f"{f'-{args.procesadores}proc' if limitado else ''}.md"
    (carpeta / nombre).write_text(informe, encoding="utf-8")
    print(f"\nGuardado en resultados/{nombre}")
    return 0


# Los cinco puntos de una cara alineada de 112x112 (la plantilla de ArcFace que usa SFace)
PLANTILLA_112 = np.array([[38.2946, 51.6963], [73.5318, 51.5014], [56.0252, 71.7366], [41.5493, 92.3655],
                          [70.7299, 92.2041]], np.float32)


def cara_inventada(cuadro: np.ndarray) -> np.ndarray:
    """Una fila de YuNet con una cara de frente en el centro del cuadro."""
    h, w = cuadro.shape[:2]
    lado = min(h, w) // 2
    x0, y0 = (w - lado) / 2, (h - lado) / 2
    puntos = PLANTILLA_112 * (lado / 112) + np.array([x0, y0], np.float32)
    return np.array([x0, y0, lado, lado, *puntos.reshape(-1), 1.0], np.float32)


def ms(desde: float) -> float:
    return (time.perf_counter() - desde) * 1000


def openvino_version() -> str:
    from importlib.metadata import version
    return version("openvino")


def armar_informe(args, cfg, limitado, resolucion, cuadros, con_cara, tiempos, memoria) -> str:
    mem_inicio, mem_modelos, mem_final, mem_pico = memoria
    lineas = [
        f"# Benchmark reconocimiento facial — {datetime.now():%Y-%m-%d %H:%M}",
        "",
        f"- CPU: {nombre_cpu()} ({os.cpu_count()} procesadores lógicos)"
        + (f", limitado a {args.procesadores}" if limitado else ""),
        f"- OpenCV {cv2.__version__}, numpy {np.__version__}, Python {sys.version.split()[0]}, "
        f"OpenVINO {openvino_version()}, hilos: {cfg.hilos_opencv}, espejo: {'sí' if cfg.espejo else 'no'}",
        f"- Reconocimiento: SFace + Intel-0095 (vector de {vision.DIMENSION} valores)",
        f"- Origen: {'cuadros sintéticos' if args.sin_camara else f'cámara {cfg.indice_camara} ({cfg.backend_camara})'}"
        f", {resolucion}, YuNet a {cfg.ancho_deteccion} px de ancho",
        f"- Cuadros: {cuadros} en {args.segundos:.0f} s ({con_cara} con cara)",
        f"- Galería sintética: {args.socios} socios × {args.plantillas} vectores",
        "- Servicios corriendo en esta PC: "
        + ", ".join(f"{n} {'sí' if puerto_abierto(p) else 'no'}" for n, p in SERVICIOS.items()),
        "",
        "| Etapa | Mediana (ms) | p95 (ms) | Muestras |",
        "|---|---:|---:|---:|",
    ]
    medianas = {}
    for etapa, valores in tiempos.items():
        if not valores:
            lineas.append(f"| {etapa} | - | - | 0 |")
            continue
        v = np.array(valores)
        medianas[etapa] = float(np.median(v))
        lineas.append(f"| {etapa} | {np.median(v):.2f} | {np.percentile(v, 95):.2f} | {len(v)} |")
    camino = sum(medianas.get(k, 0) for k in ("deteccion", "alineacion", "vector", "busqueda"))
    lineas += [
        "",
        f"- Cuadro escaneado completo (detección + alineación + vector + búsqueda): {camino:.1f} ms "
        f"→ hasta {1000 / camino:.0f} cuadros por segundo de reconocimiento" if camino else "",
        f"- Cuadro sin nadie (solo detección): {medianas.get('deteccion', 0):.1f} ms",
        "- La lectura incluye la espera a la cámara: mide sus cuadros por segundo, no el costo de CPU."
        if not args.sin_camara else "- Lectura = generar un cuadro de ruido.",
        f"- Memoria del proceso: {mem_inicio:.0f} MB al arrancar, {mem_modelos:.0f} MB con los modelos y la galería, "
        f"{mem_final:.0f} MB al final, pico {mem_pico:.0f} MB",
    ]
    return "\n".join(lineas) + "\n"


if __name__ == "__main__":
    sys.exit(main())
