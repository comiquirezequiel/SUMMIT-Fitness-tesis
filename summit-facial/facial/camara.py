"""Lectura de la cámara en su propio hilo. Guarda solo el último cuadro: quien lo usa nunca procesa cuadros viejos."""
import threading
import time

import cv2

BACKENDS = {"dshow": cv2.CAP_DSHOW, "msmf": cv2.CAP_MSMF, "auto": cv2.CAP_ANY}


class Camara:
    def __init__(self, indice: int, backend: str, ancho: int, alto: int):
        self._indice, self._backend, self._ancho, self._alto = indice, backend, ancho, alto
        self._cap = None
        self._hilo = None
        self._corriendo = False
        self._lock = threading.Lock()
        self._cuadro = None
        self._numero = 0
        self._fallas_seguidas = 0
        self.fps = 0.0

    def iniciar(self):
        if self._backend not in BACKENDS:
            raise ValueError(f"backend_camara inválido: {self._backend} (opciones: {', '.join(BACKENDS)})")
        self._cap = cv2.VideoCapture(self._indice, BACKENDS[self._backend])
        if not self._cap.isOpened():
            raise RuntimeError(f"No se pudo abrir la cámara {self._indice} con {self._backend}. ¿La está usando otro "
                               "programa (por ejemplo el navegador)? Probá con otro indice_camara o backend_camara.")
        self._cap.set(cv2.CAP_PROP_FRAME_WIDTH, self._ancho)
        self._cap.set(cv2.CAP_PROP_FRAME_HEIGHT, self._alto)
        self._corriendo = True
        self._hilo = threading.Thread(target=self._leer_siempre, name="camara", daemon=True)
        self._hilo.start()

    def _leer_siempre(self):
        inicio, cuadros = time.perf_counter(), 0
        while self._corriendo:
            ok, cuadro = self._cap.read()  # read() libera el GIL mientras espera a la cámara
            if not ok:
                self._fallas_seguidas += 1
                time.sleep(0.01)
                continue
            self._fallas_seguidas = 0
            with self._lock:
                self._cuadro = cuadro
                self._numero += 1
            cuadros += 1
            transcurrido = time.perf_counter() - inicio
            if transcurrido >= 1.0:
                self.fps, inicio, cuadros = cuadros / transcurrido, time.perf_counter(), 0

    def leer(self):
        """(número, cuadro) del último cuadro; el número sirve para no procesar dos veces el mismo."""
        with self._lock:
            return self._numero, self._cuadro

    @property
    def falla(self) -> bool:
        return self._fallas_seguidas > 50

    def detener(self):
        self._corriendo = False
        if self._hilo:
            self._hilo.join(timeout=2)
        if self._cap:
            self._cap.release()
