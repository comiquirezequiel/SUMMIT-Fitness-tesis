"""Capturas del alta que se parecen entre sí: una referencia mala hace que después se rechace al socio de verdad.

Cada captura nueva tiene que parecerse a TODAS las ya aceptadas (similitud >= consistencia_alta_min). Si no, se
descarta y se vuelve a tomar en el momento. Si se rechazan varias seguidas, lo más probable es que la mala sea una de
las primeras: se empieza de nuevo desde la última captura.

Medido el 19/11/2026 con la webcam de la notebook: un alta buena dio 0,83 a 0,90 entre capturas y una floja (de noche,
con poca luz) 0,43 a 0,61; con la floja el socio fue rechazado dos veces. El umbral se calibra con la cámara del gimnasio.
"""
import math
from dataclasses import dataclass
from itertools import combinations

import cv2
import numpy as np

from . import vision
from .config import Config

ACEPTADA = "ACEPTADA"
RECHAZADA = "RECHAZADA"
REINICIO = "REINICIO"

GIRO_FRENTE_MAX = 0.12  # más exigente que para reconocer: la referencia tiene que ser bien de frente
PAUSA_ENTRE_CAPTURAS_S = 0.8  # para que las capturas no sean el mismo instante repetido
RECHAZOS_PARA_ABANDONAR = 12  # con la luz así no se va a lograr: mejor avisar que seguir intentando
LADO_FOTO = 480  # la foto del socio: cuadrada, como las que saca el panel (CapturaFoto)


def parecidos(cfg: Config, plantillas: dict[int, np.ndarray], vectores: list[np.ndarray],
              excluir: int) -> list[tuple[int, float]]:
    """(id, similitud) de las otras personas enroladas con una cara parecida a la del alta, de la más parecida a la menos:
    la cámara podría confundirlas. Si es la misma persona con dos cuentas, no reconocería a ninguna de las dos (ninguna le
    saca ventaja a la otra)."""
    buscador = vision.Buscador({i: m for i, m in plantillas.items() if i != excluir})
    if not len(buscador.ids) or not vectores:
        return []
    maximos = np.max(np.stack([buscador.puntajes(v) for v in vectores]), axis=0)
    encontrados = [(int(i), float(s)) for i, s in zip(buscador.ids, maximos) if s >= cfg.umbral_parecido_alta]
    return sorted(encontrados, key=lambda par: -par[1])


class CapturasAlta:
    def __init__(self, cantidad: int, consistencia_min: float, rechazos_max: int = 3):
        self.cantidad = cantidad
        self.consistencia_min = consistencia_min
        self.rechazos_max = rechazos_max
        self.vectores: list[np.ndarray] = []
        self._rechazos_seguidos = 0
        self.rechazos_totales = 0
        self.reinicios = 0

    @property
    def completa(self) -> bool:
        return len(self.vectores) >= self.cantidad

    def agregar(self, vector: np.ndarray) -> str:
        if not self.vectores or min(float(v @ vector) for v in self.vectores) >= self.consistencia_min:
            self.vectores.append(vector)
            self._rechazos_seguidos = 0
            return ACEPTADA
        self.rechazos_totales += 1
        self._rechazos_seguidos += 1
        if self._rechazos_seguidos >= self.rechazos_max:
            # Las nuevas coinciden entre sí pero no con las anteriores: las malas eran las de antes
            self.vectores = [vector]
            self._rechazos_seguidos = 0
            self.reinicios += 1
            return REINICIO
        return RECHAZADA

    def resumen(self) -> tuple[float, float]:
        """(mínima, promedio) de la similitud entre cada par de capturas."""
        pares = [float(a @ b) for a, b in combinations(self.vectores, 2)]
        return (min(pares), float(np.mean(pares))) if pares else (1.0, 1.0)


def recortar_foto(cuadro: np.ndarray, fila: np.ndarray) -> bytes:
    """Foto del socio: un cuadrado alrededor de la cara (con pelo y cuello), de LADO_FOTO px, en JPG.
    Sin espejar, como la guarda el panel."""
    alto, ancho = cuadro.shape[:2]
    x, y, w, h = (float(v) for v in fila[:4])
    lado = min(2.2 * max(w, h), ancho, alto)
    cx, cy = x + w / 2, y + h / 2 - 0.1 * h
    x0 = int(round(min(max(cx - lado / 2, 0), ancho - lado)))
    y0 = int(round(min(max(cy - lado / 2, 0), alto - lado)))
    recorte = cuadro[y0:y0 + int(lado), x0:x0 + int(lado)]
    recorte = cv2.resize(recorte, (LADO_FOTO, LADO_FOTO), interpolation=cv2.INTER_AREA)
    ok, jpg = cv2.imencode(".jpg", recorte, [cv2.IMWRITE_JPEG_QUALITY, 90])
    if not ok:
        raise RuntimeError("No se pudo codificar la foto")
    return jpg.tobytes()


@dataclass
class PasoCaptura:
    mensaje: str  # la indicación para la persona ("Mirá de frente a la cámara")
    fila: np.ndarray | None  # el rostro, para dibujar el recuadro
    listo: bool  # el rostro está en condiciones de capturar
    evento: str | None = None  # ACEPTADA, RECHAZADA o REINICIO si en este cuadro se tomó una captura


class SesionCaptura:
    """Las capturas del alta, cuadro por cuadro. La usan enrolar.py, con su ventana, y el servicio de la cámara cuando
    recepción pide un alta desde el panel (sin ventana: el progreso se ve en SUMMIT)."""

    def __init__(self, cfg: Config, detector, reconocedor, cantidad: int):
        self._cfg = cfg
        self._detector = detector
        self._reconocedor = reconocedor
        self._quietud = vision.Quietud(cfg)
        self.capturas = CapturasAlta(cantidad, cfg.consistencia_alta_min)
        self.foto: bytes | None = None  # la captura más de frente (recepción la puede usar como foto del socio)
        self._giro_foto = math.inf
        self.aviso = ""
        self._aviso_hasta = 0.0
        self._inicio_captura = None
        self._pausa_hasta = 0.0

    @property
    def completa(self) -> bool:
        return self.capturas.completa

    @property
    def abandonada(self) -> bool:
        return self.capturas.rechazos_totales >= RECHAZOS_PARA_ABANDONAR

    @property
    def terminada(self) -> bool:
        return self.completa or self.abandonada

    def aviso_activo(self, ahora: float) -> bool:
        return bool(self.aviso) and ahora < self._aviso_hasta

    def procesar(self, cuadro: np.ndarray, ahora: float) -> PasoCaptura:
        cfg = self._cfg
        if self._inicio_captura is None:
            self._inicio_captura = ahora
        caras = self._detector.detectar(cuadro)
        if not caras:
            self._quietud.reiniciar()
            return PasoCaptura("Acercate a la cámara", None, False)
        fila = vision.mayor_rostro(caras)
        quieto = self._quietud.agregar(fila)
        pose = vision.evaluar_pose(fila, cfg)
        # Si en unos segundos no logra quedar bien de frente, alcanza con la tolerancia del reconocimiento
        giro_max = GIRO_FRENTE_MAX if ahora - self._inicio_captura <= cfg.segundos_por_captura_alta else cfg.giro_max
        giro = abs(vision.giro(fila))
        de_frente = pose.valido and giro <= giro_max
        mensaje = pose.motivo or ("Mirá de frente a la cámara" if not de_frente else "Quedate quieto")
        if not (ahora >= self._pausa_hasta and de_frente and quieto):
            return PasoCaptura(mensaje, fila, False)

        alineada = self._reconocedor.alinear(cuadro, fila)
        imagen = vision.evaluar_imagen(alineada, cfg)
        if not imagen.valido:
            return PasoCaptura(imagen.motivo, fila, False)
        resultado = self.capturas.agregar(self._reconocedor.vector(cuadro, fila, alineada))
        self._inicio_captura, self._pausa_hasta = ahora, ahora + PAUSA_ENTRE_CAPTURAS_S
        self._quietud.reiniciar()
        if resultado == REINICIO:  # las capturas de antes se descartaron: la foto también
            self.foto, self._giro_foto = None, math.inf
        if resultado in (ACEPTADA, REINICIO) and giro < self._giro_foto:
            self.foto, self._giro_foto = recortar_foto(cuadro, fila), giro
        if resultado == ACEPTADA:
            return PasoCaptura(f"Captura {len(self.capturas.vectores)} de {self.capturas.cantidad} lista", fila, True,
                               ACEPTADA)
        self.aviso = ("Las capturas no coinciden: revisá la luz. Empezamos de nuevo" if resultado == REINICIO
                      else "Esa salió distinta: mejorá la luz y quedate quieto")
        self._aviso_hasta = ahora + 2.5
        return PasoCaptura(self.aviso, fila, False, resultado)
