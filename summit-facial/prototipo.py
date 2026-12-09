"""Fase 1: reconocimiento en vivo con la webcam, en una ventana de prueba.

    .venv\\Scripts\\python prototipo.py

Muestra el video con el recuadro (gris: acomodándose; amarillo: escaneando; verde: reconocido; si no reconoce a
nadie, sigue escaneando sin responder), la respuesta con el puntaje y, abajo, los tiempos por etapa y la memoria.
Cada respuesta, y cada persona que se fue sin que se la reconociera, queda en datos/registro_prototipo.csv (solo
puntajes, sin imágenes). Salir: Esc o q.

En la fase 2 esto deja de ser una ventana: la respuesta se le pasa a SUMMIT y aparece la ficha en recepción.
"""
import sys
import time

import cv2

from facial import pantalla as p
from facial.camara import Camara
from facial.config import cargar, ruta_de
from facial.galeria import Galeria
from facial.motor import AJUSTANDO, DESCANSO, ESCANEANDO, Motor, iniciar_opencv
from facial.sistema import memoria_mb

VENTANA = "SUMMIT facial - prototipo"
SEGUNDOS_RESPUESTA = 4.0  # cuánto queda la respuesta en pantalla


def main():
    cfg = cargar()
    iniciar_opencv(cfg)
    galeria = Galeria(ruta_de(cfg.galeria))
    if not galeria.socios():
        print("La galería está vacía: primero enrolá a alguien con  enrolar.py --id 1 --nombre \"Nombre Apellido\"")
        print("(igual se abre la ventana, pero no va a reconocer a nadie)")
    nombres = galeria.socios()

    camara = Camara(cfg.indice_camara, cfg.backend_camara, cfg.ancho_camara, cfg.alto_camara)
    camara.iniciar()

    def al_responder(r):  # solo llegan reconocimientos: si no reconoce a nadie, no responde
        extra = (" (repetida, no se registra de nuevo)" if r.repetida else "") + \
                (" | lectura guardada en la galería" if r.a_galeria else "")
        print(f"RECONOCIDO {nombres.get(r.id_socio)} puntaje {r.puntaje:.3f} margen "
              f"{'-' if r.margen is None else f'{r.margen:.3f}'} {r.cuadros} cuadros {r.duracion_s:.2f} s"
              f"{' (un cuadro)' if r.inmediata else ''}{extra}")

    motor = Motor(cfg, camara, galeria, al_responder)
    motor.iniciar()
    cv2.namedWindow(VENTANA, cv2.WINDOW_NORMAL)
    cv2.resizeWindow(VENTANA, 960, 720)

    ultimo, cuadros, inicio, fps_pantalla = -1, 0, time.perf_counter(), 0.0
    try:
        while True:
            numero, cuadro = camara.leer()
            if cuadro is None or numero == ultimo:
                if camara.falla:
                    print("La cámara dejó de entregar imágenes.")
                    break
                if cv2.waitKey(5) & 0xFF in (27, ord("q")):
                    break
                continue
            ultimo = numero
            img = dibujar(p.espejar(cuadro), motor.estado(), nombres)
            cuadros += 1
            if time.perf_counter() - inicio >= 1.0:
                fps_pantalla, cuadros, inicio = cuadros / (time.perf_counter() - inicio), 0, time.perf_counter()
            actual, _ = memoria_mb()
            p.texto(img, f"pantalla {fps_pantalla:4.1f} fps | camara {camara.fps:4.1f} | RAM {actual:5.0f} MB",
                    8, img.shape[0] - 30, 0.45)
            cv2.imshow(VENTANA, img)
            tecla = cv2.waitKey(1) & 0xFF
            if tecla in (27, ord("q")) or cv2.getWindowProperty(VENTANA, cv2.WND_PROP_VISIBLE) < 1:
                break
    finally:
        motor.detener()
        camara.detener()
        cv2.destroyAllWindows()


def dibujar(img, e, nombres):
    reciente = e.respuesta is not None and time.monotonic() - e.respuesta_en < SEGUNDOS_RESPUESTA
    p.franja(img, 64, arriba=True)
    p.franja(img, 48, arriba=False)

    if reciente:
        r = e.respuesta
        color = p.VERDE
        titulo = nombres.get(r.id_socio, f"Socio {r.id_socio}")
        detalle = (f"puntaje {r.puntaje:.3f}  margen {'-' if r.margen is None else f'{r.margen:.3f}'}  "
                   f"{r.cuadros} cuadros en {r.duracion_s:.2f} s{' (un cuadro)' if r.inmediata else ''}"
                   f"{'  - ya registrado' if r.repetida else ''}{'  - guardada en la galería' if r.a_galeria else ''}")
        p.texto(img, titulo, 12, 30, 0.85, color, 2)
        p.texto(img, detalle, 12, 54, 0.45)
    else:
        color = {ESCANEANDO: p.AMARILLO, AJUSTANDO: p.GRIS, DESCANSO: p.GRIS}.get(e.fase, p.GRIS)
        p.texto(img, e.mensaje if e.fase != DESCANSO else "", 12, 36, 0.8, color, 2)

    if e.rostro is not None:
        x, y, w, h = p.recuadro(img, e.rostro, color if (reciente or e.fase == ESCANEANDO) else p.GRIS)
        if e.candidato and e.fase == ESCANEANDO:
            id_c, punt = e.candidato
            p.texto(img, f"{nombres.get(id_c, id_c)} {punt:.2f}", x, max(78, y - 8), 0.45, p.AMARILLO)

    t = e.tiempos_ms
    partes = [f"{k} {t[k]:.1f}" for k in ("deteccion", "alineacion", "vector", "busqueda") if k in t]
    p.texto(img, " | ".join([f"ms: {' | '.join(partes)}"] * bool(partes) + [f"reconocimiento {e.fps:4.1f} fps"]),
            8, img.shape[0] - 10, 0.45)
    return img


if __name__ == "__main__":
    sys.exit(main())
