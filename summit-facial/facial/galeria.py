"""Galería de vectores del PROTOTIPO: un archivo JSON local, sin cifrar, solo para las pruebas de la fase 1.

No guarda imágenes: solo los vectores (vision.DIMENSION valores). Cada socio tiene dos tipos de plantillas:
- "alta": las capturas de frente del alta. Son la referencia fija y nunca se reemplazan solas.
- "reciente": la lectura de cada ingreso sin dudas. Se guardan las últimas `recientes_max`; cada lectura nueva
  reemplaza a la más vieja. Sirven para seguir reconociendo al socio si cambia (barba, pelo, anteojos, la luz del día).

Para que un error no se refuerce solo (deriva), una lectura entra solo si fue clara y se parece a las fotos de ALTA,
no solo a otras lecturas recientes (ver `admite_reciente`).

En la fase 2 la galería pasa a MySQL (SUMMIT), cifrada, y se borra junto con la baja del socio. Este archivo está en
.gitignore y no tiene que salir de la PC de pruebas.
"""
import json
from datetime import datetime
from pathlib import Path

import numpy as np

from .config import Config
from .decision import RECONOCIDO, Respuesta
from .vision import DIMENSION, vigente

ALTA = "alta"
RECIENTE = "reciente"


def _plantilla(tipo: str, vector: np.ndarray, **extra) -> dict:
    return {"tipo": tipo, "fecha": datetime.now().isoformat(timespec="seconds"), **extra,
            "vector": [round(float(x), 6) for x in vector]}


class Galeria:
    def __init__(self, ruta: Path):
        self._ruta = Path(ruta)
        self._socios: dict[int, dict] = {}
        if self._ruta.exists():
            datos = json.loads(self._ruta.read_text(encoding="utf-8"))
            self._socios = {int(k): v for k, v in datos.get("socios", {}).items()}

    def socios(self) -> dict[int, str]:
        return {i: s["nombre"] for i, s in sorted(self._socios.items())}

    def nombre(self, id_socio: int) -> str:
        return self._socios[id_socio]["nombre"]

    def existe(self, id_socio: int) -> bool:
        return id_socio in self._socios

    def plantillas(self) -> dict[int, np.ndarray]:
        """Todas las plantillas (alta y recientes) de cada socio: contra esto se reconoce. Las de 128 valores (de cuando
        era solo SFace) quedan afuera: ese socio necesita --reemplazar."""
        return {i: np.array([p["vector"] for p in s["plantillas"] if vigente(p["vector"])],
                            dtype=np.float32).reshape(-1, DIMENSION)
                for i, s in self._socios.items()}

    def anclas(self, id_socio: int) -> np.ndarray:
        """Solo las capturas del alta."""
        return np.array([p["vector"] for p in self._socios[id_socio]["plantillas"]
                         if p["tipo"] == ALTA and vigente(p["vector"])], dtype=np.float32).reshape(-1, DIMENSION)

    def cantidad_plantillas(self, id_socio: int) -> tuple[int, int]:
        """(de alta, recientes)."""
        tipos = [p["tipo"] for p in self._socios[id_socio]["plantillas"]]
        return tipos.count(ALTA), tipos.count(RECIENTE)

    def enrolar(self, id_socio: int, nombre: str, vectores: list[np.ndarray]):
        """Alta o nuevo enrolamiento: reemplaza TODAS las plantillas del socio (también las recientes)."""
        self._socios[id_socio] = {"nombre": nombre, "plantillas": [_plantilla(ALTA, v) for v in vectores]}

    def agregar_reciente(self, id_socio: int, vector: np.ndarray, puntaje: float, maximo: int):
        """Suma la lectura de un ingreso; si ya hay `maximo` recientes, se va la más vieja."""
        plantillas = self._socios[id_socio]["plantillas"]
        plantillas.append(_plantilla(RECIENTE, vector, puntaje=round(float(puntaje), 4)))
        recientes = [i for i, p in enumerate(plantillas) if p["tipo"] == RECIENTE]
        sobran = set(recientes[:max(0, len(recientes) - maximo)])
        self._socios[id_socio]["plantillas"] = [p for i, p in enumerate(plantillas) if i not in sobran]

    def borrar(self, id_socio: int) -> bool:
        return self._socios.pop(id_socio, None) is not None

    def guardar(self):
        self._ruta.parent.mkdir(parents=True, exist_ok=True)
        temporal = self._ruta.with_suffix(".tmp")
        temporal.write_text(json.dumps({"socios": {str(k): v for k, v in self._socios.items()}}), encoding="utf-8")
        temporal.replace(self._ruta)  # reemplazo de una vez: un corte a mitad de camino no deja el archivo roto


def admite_reciente(r: Respuesta, anclas: np.ndarray, cfg: Config) -> bool:
    """Una lectura entra a la galería solo si no dejó ninguna duda.

    - Fue un reconocimiento nuevo (no la misma persona que sigue parada enfrente).
    - Su puntaje supera umbral_galeria, que es más alto que el de acceso.
    - Se parece a las fotos de alta del socio, no solo a lecturas recientes.
    (La mayoría y el margen sobre el segundo candidato ya los exige toda respuesta: ver decision.py.)
    """
    if cfg.recientes_max <= 0 or r.tipo != RECONOCIDO or r.repetida:
        return False
    if r.vector is None or not len(anclas) or r.puntaje < cfg.umbral_galeria:
        return False
    return float(np.max(anclas @ r.vector)) >= cfg.umbral_galeria
