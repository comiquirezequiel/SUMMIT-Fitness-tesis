"""Detección (YuNet), alineación y vector (SFace + Intel-0095), filtros de calidad y búsqueda contra la galería.

Una fila de YuNet tiene 15 valores: caja (x, y, ancho, alto), cinco puntos (ojo derecho, ojo izquierdo, nariz,
comisura derecha, comisura izquierda; cada uno x, y) y la confianza. Acá las filas siempre están en coordenadas del
cuadro de la cámara, aunque YuNet haya corrido sobre una versión achicada.

El vector de una cara junta los de dos reconocedores: SFace (128 valores, OpenCV) y face-reidentification-retail-0095
de Intel (256 valores, OpenVINO). Cada parte va normalizada y dividida por raíz de 2, así la similitud entre dos vectores
es el promedio de la de SFace y la de Intel. Se equivocan en casos distintos y juntos reconocen más socios con el mismo
riesgo: en LFW con 1.680 socios, 97,0 % contra 95,0 % de SFace solo (comparacion-modelos-faciales, informe.md, "Tercera
ronda"). Los vectores de 128 valores (de cuando era solo SFace) no se pueden comparar con estos: ver `vigente`.
"""
import math
from dataclasses import dataclass

import cv2
import numpy as np

from .config import Config, ruta_de

DIMENSION_SFACE = 128
DIMENSION_INTEL = 256
DIMENSION = DIMENSION_SFACE + DIMENSION_INTEL

# Dónde quedan los cinco puntos en la cara alineada de Intel-0095 (128x128), según su README
PLANTILLA_INTEL = np.array([[0.31556875, 0.46157411], [0.68262292, 0.46157411], [0.5002625, 0.64050536],
                            [0.34947188, 0.82469196], [0.65343646, 0.82469196]], np.float32) * 128


class Detector:
    def __init__(self, ruta_modelo, cfg: Config):
        self._cfg = cfg
        self._tam_entrada = None  # (ancho, alto) con que corre YuNet
        self._escala = 1.0
        self._yunet = cv2.FaceDetectorYN.create(
            str(ruta_modelo), "", (cfg.ancho_deteccion, cfg.ancho_deteccion), cfg.confianza_deteccion,
            cfg.nms_deteccion, 50)

    def detectar(self, cuadro: np.ndarray) -> list[np.ndarray]:
        alto, ancho = cuadro.shape[:2]
        # La cámara puede entregar otra resolución que la pedida: el tamaño de entrada sale del cuadro real
        escala = ancho / self._cfg.ancho_deteccion
        tam = (self._cfg.ancho_deteccion, max(1, round(alto / escala)))
        if tam != self._tam_entrada:
            self._yunet.setInputSize(tam)
            self._tam_entrada, self._escala = tam, escala
        chico = cv2.resize(cuadro, tam, interpolation=cv2.INTER_AREA) if escala != 1 else cuadro
        _, caras = self._yunet.detect(chico)
        if caras is None:
            return []
        caras = caras.astype(np.float32).copy()
        caras[:, :14] *= self._escala
        return [fila for fila in caras]


def vigente(vector) -> bool:
    """Si el vector es del reconocedor actual (SFace + Intel). Los de 128 valores, de cuando era solo SFace, no se
    pueden comparar con estos: se ignoran, y ese socio necesita un alta nueva."""
    return np.asarray(vector).size == DIMENSION


def _normalizado(v) -> np.ndarray:
    v = np.asarray(v, dtype=np.float32).reshape(-1)
    return v / np.linalg.norm(v)


class Reconocedor:
    def __init__(self, ruta_sface, ruta_intel, espejo: bool = False, hilos: int | None = None):
        import openvino as ov  # acá y no arriba: los tests de lo demás no lo necesitan
        self._sface = cv2.FaceRecognizerSF.create(str(ruta_sface), "")
        config = {"INFERENCE_NUM_THREADS": int(hilos)} if hilos else {}
        self._intel = ov.Core().compile_model(str(ruta_intel), "CPU", config)
        self._espejo = espejo

    @classmethod
    def desde_config(cls, cfg: Config) -> "Reconocedor":
        return cls(ruta_de(cfg.modelo_reconocimiento), ruta_de(cfg.modelo_reconocimiento_intel), cfg.espejo,
                   cfg.hilos_opencv)

    def alinear(self, cuadro: np.ndarray, fila: np.ndarray) -> np.ndarray:
        """Recorte de 112x112 con los ojos y la boca en posiciones fijas (el de SFace; también se usa para revisar la
        luz y la nitidez)."""
        return self._sface.alignCrop(cuadro, fila)

    @staticmethod
    def alinear_intel(cuadro: np.ndarray, fila: np.ndarray) -> np.ndarray:
        """Recorte de 128x128 que pide Intel-0095: los cinco puntos llevados a su plantilla."""
        m, _ = cv2.estimateAffinePartial2D(fila[4:14].reshape(5, 2), PLANTILLA_INTEL, method=cv2.LMEDS)
        return cv2.warpAffine(cuadro, m, (128, 128), borderValue=0)

    def _sface_vector(self, alineada: np.ndarray) -> np.ndarray:
        return _normalizado(self._sface.feature(alineada))

    def _intel_vector(self, cara: np.ndarray) -> np.ndarray:
        """La cara en BGR con valores de 0 a 255, como canales x alto x ancho (lo que dice su README)."""
        entrada = np.ascontiguousarray(cara.transpose(2, 0, 1)[None].astype(np.float32))
        return _normalizado(self._intel(entrada)[0])

    def vector(self, cuadro: np.ndarray, fila: np.ndarray, alineada: np.ndarray | None = None) -> np.ndarray:
        """Vector de DIMENSION valores, normalizado: la similitud coseno entre dos vectores es su producto escalar.

        alineada: el recorte de SFace, si ya se calculó (para no repetirlo). Con espejo (config.espejo) cada reconocedor
        suma el vector de la misma cara espejada, a cambio de tardar el doble."""
        alineada = self.alinear(cuadro, fila) if alineada is None else alineada
        cara_intel = self.alinear_intel(cuadro, fila)
        sface, intel = self._sface_vector(alineada), self._intel_vector(cara_intel)
        if self._espejo:
            sface = _normalizado(sface + self._sface_vector(cv2.flip(alineada, 1)))
            intel = _normalizado(intel + self._intel_vector(cv2.flip(cara_intel, 1)))
        return (np.concatenate([sface, intel]) / np.sqrt(2)).astype(np.float32)


def mayor_rostro(caras: list[np.ndarray]) -> np.ndarray:
    """La persona más cerca de la cámara: la de la caja más grande."""
    return max(caras, key=lambda f: float(f[2] * f[3]))


# --- Pose y calidad ---------------------------------------------------------------------------------------------

def _ojos_y_nariz(fila):
    return fila[4:6].astype(np.float64), fila[6:8].astype(np.float64), fila[8:10].astype(np.float64)


def giro(fila: np.ndarray) -> float:
    """Giro de la cabeza a los costados: desvío de la nariz respecto del centro de los ojos, medido sobre la línea de
    los ojos y en distancias entre ojos. 0 = de frente. El signo indica el lado (no importa cuál es cuál)."""
    ojo_a, ojo_b, nariz = _ojos_y_nariz(fila)
    eje = ojo_b - ojo_a
    entre_ojos = float(np.linalg.norm(eje))
    if entre_ojos < 1:
        return math.inf
    return float(np.dot(nariz - (ojo_a + ojo_b) / 2, eje / entre_ojos) / entre_ojos)


def inclinacion(fila: np.ndarray) -> float:
    """Cabeza ladeada (oreja hacia el hombro), en grados. 0 = ojos a la misma altura."""
    ojo_a, ojo_b, _ = _ojos_y_nariz(fila)
    dx, dy = ojo_b - ojo_a
    angulo = math.degrees(math.atan2(dy, dx))
    if angulo > 90:
        angulo -= 180
    elif angulo < -90:
        angulo += 180
    return angulo


@dataclass
class Evaluacion:
    valido: bool
    motivo: str  # vacío si es válido; si no, el mensaje para la pantalla


def evaluar_pose(fila: np.ndarray, cfg: Config) -> Evaluacion:
    if fila[2] < cfg.ancho_min_rostro:
        return Evaluacion(False, "Acercate a la cámara")
    if abs(giro(fila)) > cfg.giro_max or abs(inclinacion(fila)) > cfg.inclinacion_max_grados:
        return Evaluacion(False, "Mirá de frente a la cámara")
    return Evaluacion(True, "")


def nitidez(alineada: np.ndarray) -> float:
    gris = cv2.cvtColor(alineada, cv2.COLOR_BGR2GRAY)
    return float(cv2.Laplacian(gris, cv2.CV_64F).var())


def brillo(alineada: np.ndarray) -> float:
    return float(cv2.cvtColor(alineada, cv2.COLOR_BGR2GRAY).mean())


def evaluar_imagen(alineada: np.ndarray, cfg: Config) -> Evaluacion:
    b = brillo(alineada)
    if b < cfg.brillo_min:
        return Evaluacion(False, "Falta luz en la cara")
    if b > cfg.brillo_max:
        return Evaluacion(False, "Demasiada luz en la cara")
    if nitidez(alineada) < cfg.nitidez_min:
        return Evaluacion(False, "Quedate quieto un momento")
    return Evaluacion(True, "")


class Quietud:
    """Pide varios cuadros seguidos con la cara en el mismo lugar."""

    def __init__(self, cfg: Config):
        self._cfg = cfg
        self._previo = None
        self._seguidos = 0

    def reiniciar(self):
        self._previo, self._seguidos = None, 0

    def agregar(self, fila: np.ndarray) -> bool:
        centro = np.array([fila[0] + fila[2] / 2, fila[1] + fila[3] / 2])
        if self._previo is not None and np.linalg.norm(centro - self._previo) <= self._cfg.movimiento_max * fila[2]:
            self._seguidos += 1
        else:
            self._seguidos = 1
        self._previo = centro
        return self._seguidos >= self._cfg.cuadros_quieto


# --- Búsqueda 1 contra N ----------------------------------------------------------------------------------------

class Buscador:
    """Compara un vector contra todas las plantillas de todos los socios de una vez.

    El puntaje de cada socio es el de su plantilla más parecida."""

    def __init__(self, plantillas: dict[int, np.ndarray]):
        ids = sorted(i for i, p in plantillas.items() if len(p))
        self.ids = np.array(ids, dtype=np.int64)
        bloques = [np.asarray(plantillas[i], dtype=np.float32).reshape(-1, DIMENSION) for i in ids]
        tamanos = [len(b) for b in bloques]
        self._inicios = np.concatenate(([0], np.cumsum(tamanos)[:-1])).astype(np.int64) if bloques else None
        self._matriz = np.vstack(bloques) if bloques else np.zeros((0, DIMENSION), np.float32)

    def puntajes(self, vector: np.ndarray) -> np.ndarray:
        """Un puntaje por socio, en el orden de self.ids."""
        if not len(self.ids):
            return np.zeros(0, np.float32)
        return np.maximum.reduceat(self._matriz @ vector, self._inicios)
