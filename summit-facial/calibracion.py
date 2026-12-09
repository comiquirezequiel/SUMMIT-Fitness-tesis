"""Informe de calibración: con los puntajes de las respuestas reales, si los dos umbrales están bien puestos.

    .venv\\Scripts\\python calibracion.py                     (todo datos/registro_prototipo.csv)
    .venv\\Scripts\\python calibracion.py --desde 2026-12-01  (solo desde esa fecha: por ejemplo, con la cámara nueva)

No cambia nada solo: si conviene mover un umbral, se cambia en config.local.json y se reinicia el programa de la cámara.

El registro lo escriben prototipo.py y servicio.py, solo con puntajes (sin imágenes ni nombres): una línea por
reconocimiento y una por cada persona que se fue sin respuesta. A recepción nunca se le avisa que alguien no es socio:
esas líneas quedan solo en el registro, para esto. El informe compara dos grupos:
- Reconocidos: el puntaje del socio elegido. Son, casi siempre, socios de verdad.
- Sin respuesta: personas que se fueron sin que la cámara las reconociera, con lo más alto que llegaron a sacar contra
  la galería (solo las escaneadas al menos cuadros_min cuadros: los vistazos de alguien que pasa no se anotan). Pueden ser desconocidos... o socios de verdad que la cámara no reconoció (como un socio con un alta floja
  en la prueba del 21/11). El registro no sabe cuál: hay que mirarlo con recepción.

Revisa los dos umbrales:
1. umbral_acceso (el promedio de la ventana): tiene que quedar en el hueco entre los dos grupos.
2. umbral_inmediato (un solo cuadro con puntaje alto): lo más alto que sacó en un solo cuadro alguien sin respuesta
   tiene que quedar bien por debajo.
Los errores confirmados son los ingresos que recepción anuló en SUMMIT (aparecen como "Anulado" en la actividad): si hay
muchos, el umbral está bajo. El resultado queda también en resultados/.
"""
import argparse
import csv
import sys
from dataclasses import dataclass
from datetime import datetime

import numpy as np

from facial.config import cargar, ruta_de

MINIMO_CONFIABLE = 30  # con menos respuestas por grupo, el informe es orientativo
# Si alguien sin respuesta llegó en un solo cuadro a menos de esto de umbral_inmediato, se avisa (criterio propio, no
# medido: deja lugar para que un día con otra luz no lo haga pasar)
CERCA_INMEDIATO = 0.05
SIN_RESPUESTA = ("SIN_RESPUESTA", "NO_RECONOCIDO")  # NO_RECONOCIDO: el nombre en los registros de antes del 22/11/2026


def _numeros(filas: list[dict], campo: str) -> np.ndarray:
    return np.array([float(f[campo]) for f in filas if f.get(campo)])


@dataclass
class Analisis:
    reconocidos: np.ndarray  # puntaje de cada reconocimiento
    sin_respuesta: np.ndarray  # mejor promedio de cada persona que se fue sin respuesta
    margenes: np.ndarray
    umbral_actual: float  # umbral_acceso
    inmediatos: np.ndarray  # puntaje de los reconocimientos de un solo cuadro
    cuadros_sin_respuesta: np.ndarray  # mejor cuadro suelto de cada persona que se fue sin respuesta
    umbral_inmediato: float | None = None
    con_regla_inmediata: int = 0  # reconocimientos anotados con la regla de un cuadro (los registros viejos no la tienen)

    @property
    def piso_reconocidos(self) -> float | None:
        """Lo más bajo que suele sacar un socio reconocido (percentil 5, o el mínimo si hay pocos)."""
        if not len(self.reconocidos):
            return None
        return float(np.percentile(self.reconocidos, 5) if len(self.reconocidos) >= 20 else self.reconocidos.min())

    @property
    def techo_sin_respuesta(self) -> float | None:
        return float(self.sin_respuesta.max()) if len(self.sin_respuesta) else None

    def sugerencia(self) -> tuple[float | None, str]:
        piso, techo = self.piso_reconocidos, self.techo_sin_respuesta
        if piso is None or techo is None:
            return None, "Faltan datos de alguno de los dos grupos: todavía no se puede sugerir un umbral."
        if techo >= piso:
            return None, (f"Los grupos se superponen (sin respuesta hasta {techo:.2f}, reconocidos desde {piso:.2f}). "
                          "Antes de mover el umbral hay que saber si esas personas sin respuesta eran socios: si lo "
                          "eran, el problema es el alta (repetirla con buena luz), no el umbral.")
        medio = round((piso + techo) / 2, 2)
        dentro = techo < self.umbral_actual < piso
        estado = "queda dentro del hueco" if dentro else "queda FUERA del hueco"
        return medio, (f"Hueco entre {techo:.2f} (sin respuesta) y {piso:.2f} (reconocidos): el umbral actual "
                       f"{self.umbral_actual:.2f} {estado}. El punto medio es {medio:.2f}. Si las personas sin "
                       "respuesta de arriba eran socios, no lo subas: repetí sus altas.")

    def revision_inmediato(self) -> str:
        u = self.umbral_inmediato
        if not len(self.cuadros_sin_respuesta):
            return ("Todavía no hay personas sin respuesta con su mejor cuadro anotado: no se puede revisar el umbral "
                    "de un cuadro.")
        techo = float(self.cuadros_sin_respuesta.max())
        if techo >= u - CERCA_INMEDIATO:
            return (f"Cuidado: alguien que se fue sin respuesta llegó a {techo:.2f} en un solo cuadro, y umbral_inmediato "
                    f"es {u:.2f} (quedó a menos de {CERCA_INMEDIATO:.2f}, o lo pasó pero sin margen sobre el segundo "
                    "socio). Si era un desconocido, conviene subir umbral_inmediato; si era un socio, revisá su alta y "
                    "la del socio más parecido.")
        return (f"Hay margen: lo más alto que sacó en un solo cuadro alguien sin respuesta fue {techo:.2f}, "
                f"{u - techo:.2f} por debajo de umbral_inmediato ({u:.2f}).")


def leer(ruta, desde: str | None) -> list[dict]:
    with open(ruta, newline="", encoding="utf-8") as f:
        filas = list(csv.DictReader(f))
    return [f for f in filas if not desde or f["fecha_hora"] >= desde]


def analizar(filas: list[dict], umbral_actual: float, umbral_inmediato: float | None = None) -> Analisis:
    reconocidos = [f for f in filas if f["tipo"] == "RECONOCIDO"]
    sin_respuesta = [f for f in filas if f["tipo"] in SIN_RESPUESTA]
    return Analisis(_numeros(reconocidos, "puntaje"), _numeros(sin_respuesta, "puntaje"),
                    _numeros(reconocidos, "margen"), umbral_actual,
                    _numeros([f for f in reconocidos if f.get("inmediata") == "1"], "puntaje"),
                    _numeros(sin_respuesta, "mejor_cuadro"), umbral_inmediato,
                    sum(1 for f in reconocidos if f.get("inmediata") in ("0", "1")))


def _barras(bajos: np.ndarray, altos: np.ndarray, umbral: float, titulo: str, ancho: int = 30) -> list[str]:
    bordes = np.round(np.arange(0, 1.0001, 0.05), 2)
    r, _ = np.histogram(altos, bordes)
    n, _ = np.histogram(bajos, bordes)
    tope = max(1, r.max(initial=0), n.max(initial=0))
    lineas = [titulo]
    for i in range(len(bordes) - 1):
        marca = "  <- umbral" if bordes[i] <= umbral < bordes[i + 1] else ""
        if not r[i] and not n[i] and not marca:
            continue
        lineas.append(f"{bordes[i]:.2f}-{bordes[i + 1]:.2f}  {'·' * round(n[i] / tope * ancho):>{ancho}} {n[i]:>3} | "
                      f"{r[i]:<3} {'#' * round(r[i] / tope * ancho)}{marca}")
    return lineas


def histograma(a: Analisis) -> list[str]:
    return _barras(a.sin_respuesta, a.reconocidos, a.umbral_actual,
                   "promedio     sin respuesta (·)   |  reconocidos (#)")


def histograma_cuadro(a: Analisis) -> list[str]:
    return _barras(a.cuadros_sin_respuesta, a.inmediatos, a.umbral_inmediato,
                   "un cuadro    sin respuesta (·)   |  reconocidos en un cuadro (#)")


def resumen(nombre: str, valores: np.ndarray, que: str = "respuestas") -> str:
    if not len(valores):
        return f"- {nombre}: sin datos"
    return (f"- {nombre}: {len(valores)} {que}, mínimo {valores.min():.2f}, mediana {np.median(valores):.2f}, "
            f"máximo {valores.max():.2f}")


def informe(a: Analisis, origen: str) -> str:
    _, conclusion = a.sugerencia()
    lineas = [f"# Calibración del reconocimiento facial — {datetime.now():%Y-%m-%d %H:%M}", "",
              f"Registro: {origen}", "",
              f"## Umbral del promedio (umbral_acceso = {a.umbral_actual:.2f})", "",
              resumen("Reconocidos", a.reconocidos),
              resumen("Sin respuesta (mejor promedio)", a.sin_respuesta, "personas")]
    if len(a.margenes):
        lineas.append(f"- Margen con el segundo candidato: mínimo {a.margenes.min():.2f}, mediana "
                      f"{np.median(a.margenes):.2f} ({len(a.margenes)} respuestas con más de un socio enrolado)")
    lineas += ["", "```", *histograma(a), "```", "", f"**{conclusion}**"]
    if min(len(a.reconocidos), len(a.sin_respuesta)) < MINIMO_CONFIABLE:
        lineas.append(f"\nCon menos de {MINIMO_CONFIABLE} por grupo el informe es orientativo: conviene juntar una o "
                      "dos semanas de uso real con la cámara definitiva antes de cambiar el umbral.")

    if a.umbral_inmediato is not None:
        lineas += ["", f"## Umbral de un cuadro (umbral_inmediato = {a.umbral_inmediato:.2f})", ""]
        if a.con_regla_inmediata:
            lineas.append(f"- Reconocidos en un solo cuadro: {len(a.inmediatos)} de {a.con_regla_inmediata} "
                          f"({len(a.inmediatos) / a.con_regla_inmediata:.0%}); el resto, por el promedio")
        else:
            lineas.append("- Reconocidos en un solo cuadro: sin datos (el registro es de antes de esta regla)")
        lineas.append(resumen("Sin respuesta (mejor cuadro suelto)", a.cuadros_sin_respuesta, "personas"))
        lineas += ["", "```", *histograma_cuadro(a), "```", "", f"**{a.revision_inmediato()}**", "",
                   "Quien pasó el umbral en un cuadro quedó entre los reconocidos: si fue un error, aparece anulado en "
                   "SUMMIT. Bajarlo hace que más socios entren en el acto, pero deja pasar a más desconocidos, y como "
                   "la cámara escanea mientras la persona esté enfrente, cada cuadro es una oportunidad de error."]

    lineas.append("\nLas personas sin respuesta pueden ser socios que la cámara no reconoció: revisalo con recepción. "
                  "Los errores confirmados son los ingresos anulados en SUMMIT.")
    return "\n".join(lineas) + "\n"


def main():
    a = argparse.ArgumentParser(description="Informe de calibración de los umbrales del reconocimiento facial.")
    a.add_argument("--desde", help="fecha AAAA-MM-DD desde la que se cuentan las respuestas")
    args = a.parse_args()
    cfg = cargar()
    ruta = ruta_de(cfg.registro)
    if not ruta.exists():
        print(f"No hay registro todavía ({cfg.registro}): se arma solo al usar prototipo.py o servicio.py.")
        return 1
    texto = informe(analizar(leer(ruta, args.desde), cfg.umbral_acceso, cfg.umbral_inmediato),
                    f"{cfg.registro}" + (f", desde {args.desde}" if args.desde else ""))
    print(texto)
    carpeta = ruta_de("resultados")
    carpeta.mkdir(exist_ok=True)
    destino = carpeta / f"calibracion-{datetime.now():%Y-%m-%d_%H-%M-%S}.md"
    destino.write_text(texto, encoding="utf-8")
    print(f"Guardado en resultados/{destino.name}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
