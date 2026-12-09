"""Hilo de reconocimiento: toma el último cuadro de la cámara, detecta, filtra, reconoce y decide.

La pantalla (o, en la fase 2, el aviso a SUMMIT) lee el estado con `estado()` y nunca espera a este hilo, así el video
no se traba aunque el reconocimiento tarde.
"""
import csv
import queue
import threading
import time
import traceback
from dataclasses import dataclass, field, replace
from datetime import datetime

import cv2
import numpy as np

from . import vision
from .camara import Camara
from .config import Config, ruta_de
from .decision import ControlIngreso, Respuesta
from .galeria import Galeria, admite_reciente

SIN_ROSTRO = "SIN_ROSTRO"
AJUSTANDO = "AJUSTANDO"  # hay un rostro pero no sirve todavía (lejos, de costado, moviéndose, poca luz)
ESCANEANDO = "ESCANEANDO"
DESCANSO = "DESCANSO"  # recién respondió: no escanea por un momento
FALLA = "FALLA"  # el reconocimiento da error cuadro tras cuadro: no reconoce a nadie

# Un error en un cuadro no detiene el reconocimiento: se anota y se sigue con el próximo. Si falla tantas veces seguidas
# (unos 2 segundos), recepción lo ve en el botón de la cámara
ERRORES_PARA_AVISAR = 20
PAUSA_TRAS_ERROR_S = 0.1
REPETIR_ERROR_S = 60.0  # el mismo error se anota de nuevo recién después de este tiempo

# El registro local para calibrar (datos/registro_prototipo.csv): una línea por respuesta, solo puntajes
COLUMNAS_REGISTRO = ["fecha_hora", "tipo", "id_socio", "puntaje", "mejor_cuadro", "segundo", "margen", "votos",
                     "cuadros", "duracion_s", "inmediata", "repetida", "a_galeria"]


@dataclass
class Estado:
    fase: str = SIN_ROSTRO
    mensaje: str = "Acercate a la cámara"
    rostro: np.ndarray | None = None  # fila de YuNet en coordenadas del cuadro
    respuesta: Respuesta | None = None  # la última, con el momento en que se dio
    respuesta_en: float = 0.0
    candidato: tuple[int, float] | None = None  # mejor socio del último cuadro escaneado (para calibrar)
    tiempos_ms: dict = field(default_factory=dict)
    fps: float = 0.0


class Motor:
    def __init__(self, cfg: Config, camara: Camara, galeria: Galeria, al_responder=None, log=print):
        self._cfg = cfg
        self._log = log
        self._errores_seguidos = 0
        self._anotados: dict[str, float] = {}  # error -> cuándo se anotó
        self._camara = camara
        self._galeria = galeria
        self._al_responder = al_responder
        self.detector = vision.Detector(ruta_de(cfg.modelo_deteccion), cfg)
        self.reconocedor = vision.Reconocedor.desde_config(cfg)
        self.buscador = vision.Buscador(galeria.plantillas())
        self.control = ControlIngreso(cfg)
        self._quietud = vision.Quietud(cfg)
        self._estado = Estado()
        self._lock = threading.Lock()
        self._corriendo = False
        self._hilo = None
        self._pausar = threading.Event()  # pedido de pausa (recepción pidió un alta o una foto)
        self._en_pausa = threading.Event()  # el hilo ya no está usando el detector ni el reconocedor
        # Desde el hilo principal: (socio, liberar). Anulado: se lo registra si sale de cuadro y vuelve. liberar: su
        # ingreso no se pudo avisar a SUMMIT, y se lo intenta de nuevo aunque siga enfrente
        self._olvidar = queue.SimpleQueue()

    def olvidar(self, id_socio: int):
        """Recepción anuló su ingreso: si sale de cuadro y vuelve, se lo registra de nuevo."""
        self._olvidar.put((id_socio, False))

    def liberar(self, id_socio: int):
        """Su ingreso no llegó a SUMMIT: si sigue enfrente (o vuelve), se lo registra de nuevo sin esperar la pausa."""
        self._olvidar.put((id_socio, True))

    def pausar(self, espera_s: float = 2.0):
        """Deja de reconocer hasta reanudar(): mientras tanto otro puede usar el detector y el reconocedor."""
        self._en_pausa.clear()
        self._pausar.set()
        self._en_pausa.wait(espera_s)

    def cambiar_camara(self, camara: Camara):
        """Después de reabrir la cámara (se había desconectado). Llamar con el motor en pausa."""
        self._camara = camara

    def reanudar(self):
        self.control.escaneo.reiniciar()
        self._quietud.reiniciar()
        self._pausar.clear()

    def iniciar(self):
        self._corriendo = True
        self._hilo = threading.Thread(target=self._bucle, name="reconocimiento", daemon=True)
        self._hilo.start()

    @property
    def vivo(self) -> bool:
        return self._hilo is not None and self._hilo.is_alive()

    def detener(self):
        self._corriendo = False
        if self._hilo:
            self._hilo.join(timeout=2)

    def recargar(self):
        """La galería cambió desde afuera (altas o bajas en SUMMIT): se rearma el buscador. Si cambiaron los socios,
        el escaneo en curso vuelve a empezar solo (ver Escaneo.agregar)."""
        self.buscador = vision.Buscador(self._galeria.plantillas())

    def plantillas(self) -> dict[int, np.ndarray]:
        """Los vectores de todas las personas enroladas, como están en memoria."""
        return self._galeria.plantillas()

    def estado(self) -> Estado:
        with self._lock:
            return replace(self._estado, tiempos_ms=dict(self._estado.tiempos_ms))

    def _publicar(self, **cambios):
        with self._lock:
            for k, v in cambios.items():
                setattr(self._estado, k, v)

    def _bucle(self):
        periodo_reposo = 1.0 / self._cfg.fps_deteccion_max
        ultimo_numero = -1
        cuadros, inicio_fps = 0, time.perf_counter()
        while self._corriendo:
            if self._pausar.is_set():
                self._en_pausa.set()
                time.sleep(0.02)
                continue
            self._en_pausa.clear()
            camara = self._camara
            if camara is None:  # todavía no hay cámara (arrancó con la cámara apagada desde el panel)
                time.sleep(0.05)
                continue
            numero, cuadro = camara.leer()
            if cuadro is None or numero == ultimo_numero:
                time.sleep(0.003)
                continue
            ultimo_numero = numero
            t0 = time.perf_counter()
            try:
                reposo = self._procesar(cuadro)
                salida = self.control.tomar_salida()
                if salida is not None:  # se fue sin que se lo reconociera: solo queda en el registro, no se avisa
                    self._registrar(salida)
                self._errores_seguidos = 0
            except Exception as e:  # cualquier error de un cuadro: si el hilo se muriera, nadie se enteraría
                self._error_en_el_cuadro(e)
                continue
            cuadros += 1
            if time.perf_counter() - inicio_fps >= 1.0:
                self._publicar(fps=cuadros / (time.perf_counter() - inicio_fps))
                cuadros, inicio_fps = 0, time.perf_counter()
            if reposo:  # sin nadie para escanear no hace falta ir más rápido que fps_deteccion_max
                time.sleep(max(0.0, periodo_reposo - (time.perf_counter() - t0)))

    def _error_en_el_cuadro(self, e: Exception):
        self._errores_seguidos += 1
        self._anotar(f"Error en el reconocimiento (se sigue con el próximo cuadro): {type(e).__name__}: {e}",
                     traceback.format_exc())
        # Lo que se venía juntando pudo quedar a medias: se empieza de nuevo
        self.control.escaneo.reiniciar()
        self._quietud.reiniciar()
        if self._errores_seguidos >= ERRORES_PARA_AVISAR:
            self._publicar(fase=FALLA, mensaje="El reconocimiento está fallando: reiniciá el programa de la cámara",
                           rostro=None, candidato=None)
        time.sleep(PAUSA_TRAS_ERROR_S)

    def _anotar(self, mensaje: str, detalle: str = ""):
        """Al registro del programa, sin repetir el mismo mensaje en cada cuadro."""
        ahora = time.monotonic()
        if ahora - self._anotados.get(mensaje, -1e18) < REPETIR_ERROR_S:
            return
        self._anotados[mensaje] = ahora
        self._log(f"{time.strftime('%Y-%m-%d %H:%M:%S')}  {mensaje}" + (f"\n{detalle}" if detalle else ""))

    def _procesar(self, cuadro) -> bool:
        """Procesa un cuadro. Devuelve True si no hubo nada que escanear."""
        cfg, tiempos = self._cfg, {}
        t = time.perf_counter()
        caras = self.detector.detectar(cuadro)
        tiempos["deteccion"] = (time.perf_counter() - t) * 1000
        ahora = time.monotonic()
        while not self._olvidar.empty():
            id_socio, liberar = self._olvidar.get_nowait()
            if liberar:
                self.control.liberar(id_socio)
            else:
                self.control.olvidar(id_socio, ahora)
        self.control.presencia(bool(caras), ahora)

        if not caras:
            self.control.sin_rostro(ahora)
            self._quietud.reiniciar()
            self._publicar(fase=SIN_ROSTRO, mensaje="Acercate a la cámara", rostro=None, candidato=None,
                           tiempos_ms=tiempos)
            return True

        fila = vision.mayor_rostro(caras)
        if not self.control.escuchando(ahora):
            self._publicar(fase=DESCANSO, rostro=fila, tiempos_ms=tiempos)
            return True

        pose = vision.evaluar_pose(fila, cfg)
        quieto = self._quietud.agregar(fila)
        if not pose.valido or not quieto:
            self.control.sin_rostro(ahora)
            self._publicar(fase=AJUSTANDO, mensaje=pose.motivo or "Quedate quieto un momento", rostro=fila,
                           tiempos_ms=tiempos)
            return True

        t = time.perf_counter()
        alineada = self.reconocedor.alinear(cuadro, fila)
        tiempos["alineacion"] = (time.perf_counter() - t) * 1000
        imagen = vision.evaluar_imagen(alineada, cfg)
        if not imagen.valido:
            self.control.sin_rostro(ahora)
            self._publicar(fase=AJUSTANDO, mensaje=imagen.motivo, rostro=fila, tiempos_ms=tiempos)
            return True

        t = time.perf_counter()
        vector = self.reconocedor.vector(cuadro, fila, alineada)
        tiempos["vector"] = (time.perf_counter() - t) * 1000
        t = time.perf_counter()
        puntajes = self.buscador.puntajes(vector)
        tiempos["busqueda"] = (time.perf_counter() - t) * 1000

        candidato = None
        if len(puntajes):
            i = int(np.argmax(puntajes))
            candidato = (int(self.buscador.ids[i]), float(puntajes[i]))
        respuesta = self.control.cuadro(self.buscador.ids, puntajes, ahora, vector)
        if respuesta is None:
            self._publicar(fase=ESCANEANDO, mensaje="Escaneando...", rostro=fila, candidato=candidato,
                           tiempos_ms=tiempos)
            return False

        respuesta.a_galeria = self._actualizar_galeria(respuesta)
        self._publicar(fase=DESCANSO, rostro=fila, candidato=candidato, respuesta=respuesta,
                       respuesta_en=time.monotonic(), tiempos_ms=tiempos)
        if self._al_responder:  # primero el aviso a SUMMIT: anotar los puntajes no lo puede demorar ni frenar
            self._al_responder(respuesta)
        self._registrar(respuesta)
        return False

    def _actualizar_galeria(self, r: Respuesta) -> bool:
        """Guarda la lectura como reciente del socio (reemplaza a la más vieja) si no dejó dudas."""
        if r.id_socio is None or not self._galeria.existe(r.id_socio):
            return False
        if not admite_reciente(r, self._galeria.anclas(r.id_socio), self._cfg):
            return False
        self._galeria.agregar_reciente(r.id_socio, r.vector, r.puntaje, self._cfg.recientes_max)
        self._galeria.guardar()
        self.buscador = vision.Buscador(self._galeria.plantillas())  # los mismos socios: el escaneo no se corta
        return True

    def _registrar(self, r: Respuesta):
        """Una línea por respuesta con los puntajes (sin imágenes), para calibrar los umbrales después. Si el archivo no
        se puede escribir (abierto en Excel, disco lleno) se pierde esa línea, nada más."""
        try:
            self._escribir_registro(r)
        except OSError as e:
            self._anotar(f"No se pudieron anotar los puntajes para calibrar (¿está abierto en Excel?): {e}")

    def _escribir_registro(self, r: Respuesta):
        ruta = ruta_de(self._cfg.registro)
        ruta.parent.mkdir(parents=True, exist_ok=True)
        if ruta.exists():
            with ruta.open(encoding="utf-8") as f:
                encabezado = f.readline().strip()
            if encabezado != ",".join(COLUMNAS_REGISTRO):  # registro de una versión anterior: se lo deja aparte
                ruta.replace(ruta.with_name(f"{ruta.stem}-hasta-{datetime.now():%Y-%m-%d_%H-%M-%S}{ruta.suffix}"))
        nuevo = not ruta.exists()
        with ruta.open("a", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            if nuevo:
                w.writerow(COLUMNAS_REGISTRO)
            redondo = lambda x: "" if x is None else f"{x:.4f}"
            w.writerow([datetime.now().isoformat(timespec="seconds"), r.tipo, r.id_socio or "", redondo(r.puntaje),
                        redondo(r.mejor_cuadro), redondo(r.segundo), redondo(r.margen), f"{r.votos:.2f}", r.cuadros,
                        f"{r.duracion_s:.2f}", int(r.inmediata), int(r.repetida), int(r.a_galeria)])


def iniciar_opencv(cfg: Config):
    cv2.setNumThreads(cfg.hilos_opencv)
