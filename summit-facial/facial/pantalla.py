"""Dibujo sobre el video para las ventanas del prototipo. La fuente de OpenCV 5 ya dibuja tildes y la ñ."""
import cv2
import numpy as np

VERDE = (60, 180, 60)
AMARILLO = (0, 200, 230)
ROJO = (50, 50, 220)
GRIS = (170, 170, 170)
BLANCO = (255, 255, 255)
NEGRO = (0, 0, 0)


def texto(img, s: str, x: int, y: int, escala=0.6, color=BLANCO, grosor=1):
    # Sombra del mismo grosor: en OpenCV 5 un trazo más grueso también es más ancho y no calza debajo del texto
    cv2.putText(img, s, (x + 1, y + 1), cv2.FONT_HERSHEY_SIMPLEX, escala, NEGRO, grosor, cv2.LINE_AA)
    cv2.putText(img, s, (x, y), cv2.FONT_HERSHEY_SIMPLEX, escala, color, grosor, cv2.LINE_AA)


def espejar(cuadro: np.ndarray) -> np.ndarray:
    """La imagen se muestra como un espejo: es lo natural para quien se mira en la pantalla."""
    return cv2.flip(cuadro, 1)


def caja_espejada(fila: np.ndarray, ancho_cuadro: int):
    x, y, w, h = (int(round(v)) for v in fila[:4])
    return ancho_cuadro - x - w, y, w, h


def recuadro(img, fila: np.ndarray, color, grosor=2):
    x, y, w, h = caja_espejada(fila, img.shape[1])
    cv2.rectangle(img, (x, y), (x + w, y + h), color, grosor)
    return x, y, w, h


def dibujar_captura(img, sesion, paso, ahora: float):
    """Una captura del alta en curso, sobre el cuadro ya espejado."""
    from .alta import ACEPTADA, RECHAZADA, REINICIO
    franja(img, 70, arriba=True)
    capturas = sesion.capturas
    texto(img, f"Captura {min(len(capturas.vectores) + 1, capturas.cantidad)} de {capturas.cantidad}",
          12, 26, 0.55, GRIS)
    texto(img, paso.mensaje, 12, 56, 0.8, AMARILLO, 2)
    if sesion.aviso_activo(ahora):
        franja(img, 44, arriba=False)
        texto(img, sesion.aviso, 12, img.shape[0] - 16, 0.6, ROJO, 2)
    if paso.fila is not None:
        recuadro(img, paso.fila, VERDE if paso.listo else GRIS)
    if paso.evento == ACEPTADA:
        cv2.rectangle(img, (0, 0), (img.shape[1] - 1, img.shape[0] - 1), VERDE, 12)
    elif paso.evento in (RECHAZADA, REINICIO):
        cv2.rectangle(img, (0, 0), (img.shape[1] - 1, img.shape[0] - 1), ROJO, 12)
    return img


def franja(img, alto: int, arriba: bool, opacidad=0.55):
    """Banda oscura semitransparente para que el texto se lea sobre cualquier fondo."""
    y0, y1 = (0, alto) if arriba else (img.shape[0] - alto, img.shape[0])
    zona = img[y0:y1]
    zona[:] = (zona * (1 - opacidad)).astype(np.uint8)
