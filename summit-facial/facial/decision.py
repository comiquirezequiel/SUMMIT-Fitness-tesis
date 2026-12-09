"""Escaneo y reglas de decisión. Solo lógica: el tiempo se pasa de afuera para poder probarla sin cámara.

No hay tiempo mínimo ni máximo: se escanea desde el primer cuadro válido y se responde en cuanto hay seguridad.
Reglas (ver config.py para los valores):
- Puntaje alto: si un solo cuadro supera `umbral_inmediato` y le saca `margen_min` al segundo, se responde ya.
- Si no, se promedian los cuadros del último `ventana_s` (ventana móvil): se responde cuando el mejor promedio supera
  `umbral_acceso`, salió primero en `mayoria_min` de esos cuadros, le saca `margen_min` al segundo y hay al menos
  `cuadros_min` cuadros.
- Si nunca hay seguridad, sigue escaneando mientras la persona esté enfrente y no responde nada: para recepción, la
  falta de respuesta quiere decir que no es socio (o que la cámara no lo distingue) y le pide el DNI. Cuando la
  persona se va, el escaneo queda en el registro local como SIN_RESPUESTA (para calibrar), sin avisarle a nadie.
- El mismo socio no se registra de nuevo dentro de `pausa_socio_s` (sale como respuesta repetida).
- Si recepción anula su ingreso, se lo olvida: se lo vuelve a registrar en cuanto el cuadro queda vacío
  `salir_de_cuadro_s` y vuelve (no mientras siga enfrente: si la cámara se equivocó, insistiría con el mismo error).
"""
from collections import deque
from dataclasses import dataclass, field

import numpy as np

from .config import Config

RECONOCIDO = "RECONOCIDO"
SIN_RESPUESTA = "SIN_RESPUESTA"  # solo para el registro local: la persona se fue sin que se la reconociera


@dataclass
class Respuesta:
    tipo: str  # RECONOCIDO, o SIN_RESPUESTA (solo en el registro local)
    id_socio: int | None
    puntaje: float | None  # el del elegido (o el mejor promedio que se alcanzó, si no se reconoció)
    segundo: float | None  # el del segundo candidato
    votos: float  # fracción de cuadros de la ventana en que el elegido salió primero
    cuadros: int  # cuadros desde que empezó el escaneo
    duracion_s: float  # desde el primer cuadro del escaneo
    inmediata: bool  # True: un solo cuadro con puntaje alto; False: el promedio de la ventana
    repetida: bool = False  # el mismo socio ya se registró hace menos de pausa_socio_s
    a_galeria: bool = False  # la lectura se guardó en la galería del socio (lo decide el motor)
    # El puntaje más alto de un solo cuadro en todo el escaneo, contra cualquier socio: para calibrar umbral_inmediato
    mejor_cuadro: float | None = None
    # El vector de la lectura (promedio de los de la ventana): es lo que se guarda en la galería si no dejó dudas
    vector: np.ndarray | None = field(default=None, repr=False, compare=False)

    @property
    def margen(self) -> float | None:
        if self.puntaje is None or self.segundo is None:
            return None
        return self.puntaje - self.segundo


def _mejor_y_segundo(puntajes: np.ndarray) -> tuple[int, float, float | None]:
    orden = np.argsort(-puntajes)
    mejor = int(orden[0])
    return mejor, float(puntajes[mejor]), (float(puntajes[orden[1]]) if len(orden) > 1 else None)


class Escaneo:
    """Junta los puntajes de un mismo rostro y da UNA respuesta, en cuanto está seguro."""

    def __init__(self, cfg: Config):
        self._cfg = cfg
        self._salida = None
        self.reiniciar()

    def reiniciar(self):
        self._inicio = None
        self._ultimo = None
        self._ids = None
        self._cuadros = 0
        self._ventana = deque()  # (momento, puntajes, vector) de los cuadros del último ventana_s
        self._techo = None  # (puntaje, segundo, votos): lo más alto que llegó el mejor promedio
        self._mejor_cuadro = None  # el puntaje más alto de un solo cuadro

    @property
    def activo(self) -> bool:
        return self._inicio is not None

    def tomar_salida(self) -> Respuesta | None:
        """El escaneo que terminó sin respuesta porque la persona se fue (para el registro local), o None."""
        salida, self._salida = self._salida, None
        return salida

    def sin_rostro(self, ahora: float):
        """Cuadro sin un rostro válido: si pasó demasiado desde el último, la persona se fue y se descarta lo juntado."""
        if self.activo and ahora - self._ultimo > self._cfg.rostro_perdido_s:
            # Solo queda en el registro si se la llegó a escanear de verdad (cuadros_min cuadros, lo mismo que pide el
            # promedio). Un vistazo de 1 a 3 cuadros, casi siempre alguien que pasa por delante, no dice nada para
            # calibrar y haría saltar alarmas falsas en calibracion.py
            if self._cuadros >= self._cfg.cuadros_min:
                puntaje, segundo, votos = self._techo or (None, None, 0.0)
                self._salida = Respuesta(SIN_RESPUESTA, None, puntaje, segundo, votos, self._cuadros,
                                         self._ultimo - self._inicio, False, mejor_cuadro=self._mejor_cuadro)
            self.reiniciar()

    def agregar(self, ids: np.ndarray, puntajes: np.ndarray, ahora: float,
                vector: np.ndarray | None = None) -> Respuesta | None:
        self.sin_rostro(ahora)
        if self.activo and not np.array_equal(ids, self._ids):
            self.reiniciar()  # cambió la galería en medio del escaneo
        if not self.activo:
            self._inicio = ahora
            self._ids = np.array(ids)
        self._ultimo = ahora
        self._cuadros += 1
        if not len(self._ids):
            return None  # galería vacía: no hay a quién reconocer
        puntajes = np.asarray(puntajes, np.float64)
        maximo = float(puntajes.max())
        self._mejor_cuadro = maximo if self._mejor_cuadro is None else max(maximo, self._mejor_cuadro)
        self._ventana.append((ahora, puntajes, vector))
        while ahora - self._ventana[0][0] > self._cfg.ventana_s:
            self._ventana.popleft()
        return self._decidir(ahora, puntajes, vector)

    def _decidir(self, ahora: float, puntajes: np.ndarray, vector: np.ndarray | None) -> Respuesta | None:
        cfg = self._cfg
        # 1) Puntaje alto: alcanza con este cuadro
        mejor, puntaje, segundo = _mejor_y_segundo(puntajes)
        if puntaje >= cfg.umbral_inmediato and (segundo is None or puntaje - segundo >= cfg.margen_min):
            return self._respuesta(mejor, puntaje, segundo, 1.0, ahora, True, [vector])

        # 2) El promedio de los cuadros de la ventana
        matriz = np.stack([p for _, p, _ in self._ventana])
        mejor, puntaje, segundo = _mejor_y_segundo(matriz.mean(axis=0))
        votos = float(np.mean(matriz.argmax(axis=1) == mejor))
        if self._techo is None or puntaje > self._techo[0]:
            self._techo = (puntaje, segundo, votos)
        if (len(matriz) >= cfg.cuadros_min and puntaje >= cfg.umbral_acceso and votos >= cfg.mayoria_min
                and (segundo is None or puntaje - segundo >= cfg.margen_min)):
            return self._respuesta(mejor, puntaje, segundo, votos, ahora, False, [v for _, _, v in self._ventana])
        return None

    def _respuesta(self, mejor, puntaje, segundo, votos, ahora, inmediata, vectores) -> Respuesta:
        r = Respuesta(RECONOCIDO, int(self._ids[mejor]), puntaje, segundo, votos, self._cuadros,
                      ahora - self._inicio, inmediata, mejor_cuadro=self._mejor_cuadro)
        vectores = [v for v in vectores if v is not None]
        if vectores:
            promedio = np.mean(vectores, axis=0)
            r.vector = (promedio / np.linalg.norm(promedio)).astype(np.float32)
        self.reiniciar()
        return r


class ControlIngreso:
    """El escaneo más lo que pasa después de responder: la pausa por socio y el descanso entre escaneos."""

    def __init__(self, cfg: Config):
        self._cfg = cfg
        self.escaneo = Escaneo(cfg)
        self._ultimo_registro: dict[int, float] = {}
        self._descanso_hasta = -1e18
        self._esperan_salida: set[int] = set()  # anulados que siguen enfrente: se registran cuando salgan y vuelvan
        self._nadie_desde: float | None = None

    def olvidar(self, id_socio: int, ahora: float):
        """Recepción anuló el ingreso de este socio: deja de ser "el que recién pasó"."""
        anterior = self._ultimo_registro.pop(id_socio, None)
        if anterior is not None and ahora - anterior < self._cfg.pausa_socio_s:
            self._esperan_salida.add(id_socio)

    def liberar(self, id_socio: int):
        """Su ingreso no llegó a SUMMIT: no cuenta como registrado, y se lo intenta de nuevo aunque siga enfrente."""
        self._ultimo_registro.pop(id_socio, None)

    def presencia(self, hay_rostro: bool, ahora: float):
        """Con cada cuadro: si no hubo nadie en cuadro un rato, los anulados ya salieron."""
        if hay_rostro:
            self._nadie_desde = None
        elif self._nadie_desde is None:
            self._nadie_desde = ahora
        elif ahora - self._nadie_desde >= self._cfg.salir_de_cuadro_s:
            self._esperan_salida.clear()

    def escuchando(self, ahora: float) -> bool:
        """False durante el descanso después de una respuesta: no hace falta calcular vectores."""
        return ahora >= self._descanso_hasta

    def sin_rostro(self, ahora: float):
        self.escaneo.sin_rostro(ahora)

    def tomar_salida(self) -> Respuesta | None:
        return self.escaneo.tomar_salida()

    def cuadro(self, ids: np.ndarray, puntajes: np.ndarray, ahora: float,
               vector: np.ndarray | None = None) -> Respuesta | None:
        if not self.escuchando(ahora):
            return None
        r = self.escaneo.agregar(ids, puntajes, ahora, vector)
        if r is None:
            return None
        self._descanso_hasta = ahora + self._cfg.espera_tras_respuesta_s
        if r.tipo == RECONOCIDO:
            anterior = self._ultimo_registro.get(r.id_socio)
            if r.id_socio in self._esperan_salida:
                r.repetida = True  # le anularon el ingreso y no salió de cuadro: es la misma lectura de antes
            elif anterior is not None and ahora - anterior < self._cfg.pausa_socio_s:
                r.repetida = True  # sigue enfrente o volvió enseguida: no es un ingreso nuevo
            else:
                self._ultimo_registro[r.id_socio] = ahora
        return r
