"""Conexión con el backend de SUMMIT (fase 2).

- ClienteSummit: la API /api/facial/dispositivo/**, identificada con summit_token (= FACIAL_TOKEN del backend).
- GaleriaSummit: los vectores de los socios, cargados desde SUMMIT y guardados solo en memoria. En la base están
  cifrados; acá no se escriben a disco.
- PuenteSummit: lo que hace el servicio con cada respuesta del motor (avisar el ingreso, guardar la lectura en la
  galería; si SUMMIT no responde, lo reintenta) y con el paso del tiempo (contar que la cámara anda, recargar si hubo
  altas o bajas, enterarse si recepción la apagó o la prendió desde el panel).

Los "socios" de acá son las personas con alta facial: los socios y los profesores. La cámara no los distingue: SUMMIT
sabe quién es quién (un socio ingresa; un profesor marca su entrada o su salida).

Los vectores viajan como base64 de 384 float32 little-endian (vision.DIMENSION: SFace + Intel), igual que los lee el
backend (CifradoFacial). Los de 128 que hayan quedado en la base (de cuando era solo SFace) se ignoran al cargar: ese
socio no entra por la cara hasta que se le rehace el alta.
"""
import base64
import http.client
import json
import threading
import time
import urllib.error
import urllib.request
from dataclasses import dataclass

import numpy as np

from .config import Config
from .decision import RECONOCIDO, Respuesta
from .galeria import ALTA, RECIENTE
from .motor import AJUSTANDO, DESCANSO, ESCANEANDO, SIN_ROSTRO
from .vision import DIMENSION, vigente

ENCABEZADO = "X-Summit-Dispositivo"
# En las respuestas de /pedido y /estado: ENCENDIDA; APAGADA (recepción la apagó con el botón de la cámara) o PRESTADA
# (la ventana "Foto del socio" del panel la está usando). En los dos últimos casos el servicio la suelta
ENCABEZADO_CAMARA = "X-Summit-Camara"
# Socios (idUsuario separados por coma) a los que recepción les anuló un ingreso: se los puede volver a registrar
ENCABEZADO_OLVIDAR = "X-Summit-Olvidar"

# Las fases normales del reconocimiento: entre una y otra el estado se avisa como mucho cada estado_minimo_s
FASES_DE_ESCANEO = {SIN_ROSTRO, AJUSTANDO, ESCANEANDO, DESCANSO}
REINTENTO_INGRESO_S = 1.0  # entre un intento y el siguiente de un ingreso que no se pudo avisar


def vector_a_base64(vector: np.ndarray) -> str:
    return base64.b64encode(np.asarray(vector, dtype="<f4").tobytes()).decode("ascii")


def base64_a_vector(texto: str) -> np.ndarray:
    return np.frombuffer(base64.b64decode(texto), dtype="<f4").astype(np.float32)


class ErrorSummit(Exception):
    def __init__(self, mensaje: str, estado: int | None = None):
        super().__init__(mensaje)
        self.estado = estado

    @property
    def transitorio(self) -> bool:
        """Vale la pena reintentar: no hubo conexión, SUMMIT estaba ocupado (429) o tuvo un error suyo (5xx)."""
        return self.estado is None or self.estado in (408, 429) or self.estado >= 500


class ClienteSummit:
    def __init__(self, url: str, token: str, espera_s: float = 5.0):
        if not token:
            raise ErrorSummit("Falta summit_token en config.local.json: tiene que ser igual a FACIAL_TOKEN del "
                              "backend (application-local.properties).")
        self._url = url.rstrip("/") + "/api/facial/dispositivo"
        self._token = token
        self._espera_s = espera_s
        # Si el servicio tiene que usar la cámara: se actualiza con cada respuesta que lo trae. prestada: la soltó porque
        # el panel está sacando una foto (si no, porque recepción la apagó con el botón)
        self.encendida = True
        self.prestada = False
        self._olvidados: list[int] = []
        self._lock_olvidados = threading.Lock()

    def tomar_olvidados(self) -> list[int]:
        """Los socios a los que recepción les anuló un ingreso desde la última vez (se entregan una sola vez)."""
        with self._lock_olvidados:
            ids, self._olvidados = self._olvidados, []
        return ids

    def _anotar_olvidados(self, texto: str | None):
        if not texto:
            return
        ids = [int(x) for x in texto.split(",") if x.strip().isdigit()]
        with self._lock_olvidados:
            self._olvidados.extend(ids)

    def _pedir(self, metodo: str, ruta: str, cuerpo=None):
        datos = None if cuerpo is None else json.dumps(cuerpo).encode("utf-8")
        pedido = urllib.request.Request(self._url + ruta, data=datos, method=metodo,
                                        headers={ENCABEZADO: self._token, "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(pedido, timeout=self._espera_s) as r:
                camara = r.headers.get(ENCABEZADO_CAMARA)
                if camara:
                    pedida = camara.strip().upper()
                    self.encendida = pedida == "ENCENDIDA"
                    self.prestada = pedida == "PRESTADA"
                self._anotar_olvidados(r.headers.get(ENCABEZADO_OLVIDAR))
                contenido, estado = r.read(), r.status
        except urllib.error.HTTPError as e:
            try:
                mensaje = json.loads(e.read().decode("utf-8")).get("error") or str(e)
            except (ValueError, OSError):
                mensaje = str(e)
            raise ErrorSummit(mensaje, e.code) from None
        except (OSError, http.client.HTTPException) as e:  # sin conexión, no contestó a tiempo o se cortó a la mitad
            raise ErrorSummit(f"No se pudo conectar con SUMMIT en {self._url}: ¿está levantado el backend? ({e})") \
                from None
        try:
            return json.loads(contenido.decode("utf-8")) if contenido else None
        except ValueError as e:
            raise ErrorSummit(f"SUMMIT contestó algo que no se entiende en {ruta}: {e}", estado) from None

    def plantillas(self) -> dict:
        return self._pedir("GET", "/plantillas")

    def version(self) -> str:
        return self._pedir("GET", "/version")["version"]

    def alta(self, dni: str, vectores: list[np.ndarray], consentimiento: bool) -> dict:
        return self._pedir("POST", "/alta", {"dni": dni, "vectores": [vector_a_base64(v) for v in vectores],
                                             "consentimiento": consentimiento})

    def ingreso(self, id_usuario: int, puntaje: float, vector_reciente: np.ndarray | None) -> dict:
        return self._pedir("POST", "/ingreso", {
            "idUsuario": id_usuario, "puntaje": round(float(puntaje), 4),
            "vectorReciente": None if vector_reciente is None else vector_a_base64(vector_reciente)})

    def estado(self, fase: str, mensaje: str):
        self._pedir("POST", "/estado", {"fase": fase, "mensaje": mensaje})

    # --- Pedidos de recepción (alta facial desde el panel) ---

    def pedido(self) -> dict | None:
        """El pedido pendiente (SUMMIT lo pasa a "en curso"), o None."""
        return self._pedir("GET", "/pedido")

    def progreso(self, id_pedido: str, mensaje: str, capturas: int, total: int):
        self._pedir("POST", f"/pedidos/{id_pedido}/progreso", {"mensaje": mensaje, "capturas": capturas, "total": total})

    def completar_alta(self, id_pedido: str, vectores: list[np.ndarray], foto: bytes | None,
                       parecidos: list[tuple[int, float]] = ()):
        """parecidos: (idUsuario, similitud) de otras personas ya enroladas con una cara parecida. SUMMIT se lo avisa a
        quien pidió el alta."""
        self._pedir("POST", f"/pedidos/{id_pedido}/alta", {
            "vectores": [vector_a_base64(v) for v in vectores],
            "foto": None if foto is None else base64.b64encode(foto).decode("ascii"),
            "parecidos": [{"idUsuario": int(i), "similitud": round(float(s), 4)} for i, s in parecidos]})

    def fallar(self, id_pedido: str, mensaje: str):
        self._pedir("POST", f"/pedidos/{id_pedido}/error", {"mensaje": mensaje})


class GaleriaSummit:
    """Los vectores de SUMMIT en memoria, con la misma interfaz que la galería local del prototipo."""

    def __init__(self, cliente: ClienteSummit):
        self._cliente = cliente
        self._lock = threading.Lock()
        self._socios: dict[int, dict] = {}
        self.version: str | None = None
        self.recientes_max = 5
        # Socios con vectores en SUMMIT pero ninguno del reconocedor actual: necesitan un alta nueva
        self.desactualizados: list[int] = []  # ids (van al registro: sin nombres)

    def cargar(self):
        datos = self._cliente.plantillas()
        socios, desactualizados = {}, []
        for s in datos["socios"]:
            plantillas = [(p["tipo"].lower(), base64_a_vector(p["vector"])) for p in s["plantillas"]]
            plantillas = [(t, v) for t, v in plantillas if vigente(v)]
            if not plantillas:
                desactualizados.append(int(s["idUsuario"]))
                continue
            socios[int(s["idUsuario"])] = {"nombre": s["nombre"], "plantillas": plantillas}
        with self._lock:
            self._socios = socios
            self.desactualizados = desactualizados
            self.version = datos["version"]
            self.recientes_max = int(datos.get("recientesMax", 5))

    def resumen(self) -> str:
        """Para el registro: cuántos socios entran por la cara y cuántos necesitan rehacer el alta."""
        texto = f"{len(self.socios())} socios con ingreso facial"
        if self.desactualizados:
            texto += (f" ({len(self.desactualizados)} con un alta del reconocedor anterior, que hay que rehacer: "
                      f"socios {', '.join(str(i) for i in sorted(self.desactualizados))})")
        return texto

    def socios(self) -> dict[int, str]:
        with self._lock:
            return {i: s["nombre"] for i, s in sorted(self._socios.items())}

    def nombre(self, id_socio: int) -> str:
        with self._lock:
            return self._socios[id_socio]["nombre"]

    def existe(self, id_socio: int) -> bool:
        with self._lock:
            return id_socio in self._socios

    def plantillas(self) -> dict[int, np.ndarray]:
        with self._lock:
            return {i: np.stack([v for _, v in s["plantillas"]]) for i, s in self._socios.items() if s["plantillas"]}

    def anclas(self, id_socio: int) -> np.ndarray:
        with self._lock:
            vectores = [v for t, v in self._socios[id_socio]["plantillas"] if t == ALTA]
        return np.stack(vectores) if vectores else np.zeros((0, DIMENSION), np.float32)

    def contiene(self, id_socio: int, vector: np.ndarray) -> bool:
        with self._lock:
            return any(np.array_equal(v, vector) for _, v in self._socios.get(id_socio, {}).get("plantillas", []))

    def cantidad_plantillas(self, id_socio: int) -> tuple[int, int]:
        with self._lock:
            tipos = [t for t, _ in self._socios[id_socio]["plantillas"]]
        return tipos.count(ALTA), tipos.count(RECIENTE)

    def agregar_reciente(self, id_socio: int, vector: np.ndarray, puntaje: float, maximo: int):
        """Copia en memoria de lo que SUMMIT guarda con el ingreso (con el máximo de SUMMIT, no el local)."""
        with self._lock:
            if self.recientes_max <= 0 or id_socio not in self._socios:
                return
            plantillas = self._socios[id_socio]["plantillas"] + [(RECIENTE, np.asarray(vector, np.float32))]
            recientes = [i for i, (t, _) in enumerate(plantillas) if t == RECIENTE]
            sobran = set(recientes[:max(0, len(recientes) - self.recientes_max)])
            self._socios[id_socio]["plantillas"] = [p for i, p in enumerate(plantillas) if i not in sobran]

    def guardar(self):
        """No hace nada: la lectura la guarda SUMMIT cuando recibe el ingreso."""


@dataclass
class _Pendiente:
    respuesta: Respuesta
    vence: float
    intentar_en: float


class PuenteSummit:
    def __init__(self, cliente: ClienteSummit, galeria: GaleriaSummit, cfg: Config, log=print, reloj=time.monotonic):
        self._cliente = cliente
        self._galeria = galeria
        self._cfg = cfg
        self._log = log
        self._reloj = reloj
        self._pendientes: list[_Pendiente] = []  # ingresos que no se pudieron avisar
        self._lock_pendientes = threading.Lock()
        self._ultimo_estado = None
        self._estado_enviado_en = -1e18
        self._version_consultada_en = -1e18
        self._reintentar_en = -1e18
        self._pedido_consultado_en = -1e18
        self._conectado = True
        self._caido_desde = 0.0

    @property
    def encendida(self) -> bool:
        """Si el servicio tiene que usar la cámara (ni apagada con el botón ni prestada para una foto). Se entera con
        cada consulta de pedidos (una por segundo)."""
        return getattr(self._cliente, "encendida", True)

    def sin_summit(self, ahora: float) -> bool:
        """SUMMIT no responde hace soltar_sin_summit_s o más (se cerró o se está reiniciando el backend): hay que soltar
        la cámara hasta que vuelva."""
        return not self._conectado and ahora - self._caido_desde >= self._cfg.soltar_sin_summit_s

    def _sin_conexion(self, ahora: float, e: ErrorSummit):
        if self._conectado:
            self._log(f"{time.strftime('%H:%M:%S')}  Sin conexión con SUMMIT: {e}")
            self._conectado = False
            self._caido_desde = ahora
        self._reintentar_en = ahora + 2.0  # sin backend no tiene sentido reintentar en cada vuelta

    def _con_conexion(self):
        if not self._conectado:
            self._log(f"{time.strftime('%H:%M:%S')}  Conexión con SUMMIT recuperada")
            self._conectado = True

    @property
    def prestada(self) -> bool:
        """La ventana "Foto del socio" del panel la está usando (vuelve sola cuando la cierran)."""
        return getattr(self._cliente, "prestada", False)

    def olvidados(self) -> list[int]:
        """Socios a los que recepción les anuló un ingreso (se entera con cada consulta): el motor los puede volver a
        registrar en cuanto salgan de cuadro y vuelvan."""
        tomar = getattr(self._cliente, "tomar_olvidados", None)
        return tomar() if tomar else []

    def recargar_galeria(self):
        """Hubo un alta: los vectores se recargan en el próximo tic."""
        self._galeria.version = None

    def reenviar_estado(self):
        """El próximo tic manda el estado aunque no haya cambiado (después de un alta, que SUMMIT ve como "PEDIDO")."""
        self._ultimo_estado = None

    def pedido_pendiente(self, ahora: float, cada_s: float = 1.0) -> dict | None:
        """Una vez por segundo pregunta si recepción pidió un alta desde el panel (y si quiere la cámara prendida)."""
        if ahora - self._pedido_consultado_en < cada_s or ahora < self._reintentar_en:
            return None
        self._pedido_consultado_en = ahora
        try:
            pedido = self._cliente.pedido()
        except ErrorSummit as e:
            self._sin_conexion(ahora, e)
            return None
        self._con_conexion()
        return pedido

    def responder(self, r: Respuesta):
        """Se llama desde el hilo de reconocimiento con cada respuesta. Si SUMMIT no la recibe por algo pasajero, queda
        pendiente y la reintenta el hilo principal (ver reintentar), aunque la persona ya se haya ido."""
        if r.tipo != RECONOCIDO or r.repetida:
            return  # sigue enfrente o volvió enseguida: no es un ingreso nuevo
        try:
            self._enviar(r)
        except ErrorSummit as e:
            self._galeria.version = None
            if e.transitorio:
                ahora = self._reloj()
                with self._lock_pendientes:
                    self._pendientes.append(_Pendiente(r, ahora + self._cfg.reintentar_ingreso_s,
                                                       ahora + REINTENTO_INGRESO_S))
            self._log(f"{time.strftime('%H:%M:%S')}  No se pudo avisar a SUMMIT"
                      f"{' (se reintenta)' if e.transitorio else ''}: {e}")

    def reintentar(self, ahora: float) -> list[int]:
        """Desde el hilo principal: vuelve a avisar los ingresos pendientes. Devuelve los socios cuyo ingreso se dio por
        perdido: el motor los tiene que liberar, para registrarlos si siguen enfrente."""
        with self._lock_pendientes:
            listos = [p for p in self._pendientes if ahora >= p.intentar_en]
        perdidos = []
        for p in listos:
            try:
                self._enviar(p.respuesta)
            except ErrorSummit as e:
                self._galeria.version = None
                if e.transitorio and ahora < p.vence:
                    p.intentar_en = ahora + REINTENTO_INGRESO_S
                    continue
                perdidos.append(p.respuesta.id_socio)
                self._log(f"{time.strftime('%H:%M:%S')}  No se pudo registrar el ingreso del socio "
                          f"{p.respuesta.id_socio}: {e}")
            with self._lock_pendientes:
                self._pendientes.remove(p)
        return perdidos

    def _enviar(self, r: Respuesta):
        resp = self._cliente.ingreso(r.id_socio, r.puntaje, r.vector if r.a_galeria else None)
        try:
            ficha = resp["ficha"]
            # La versión nueva se adopta solo si la copia en memoria quedó igual que la base: estaba al día antes de este
            # ingreso y tiene la lectura que se guardó. Si en el medio hubo un alta, una baja o un ingreso anulado, se
            # recarga: si no, la cámara se quedaría con lo viejo
            al_dia = resp.get("versionAntes") is not None and resp.get("versionAntes") == self._galeria.version
            igual = not r.a_galeria or self._galeria.contiene(r.id_socio, r.vector)
            if al_dia and igual and resp.get("guardadaEnGaleria") == r.a_galeria:
                self._galeria.version = resp["version"]
            else:
                self._galeria.version = None  # se recarga en el próximo tic
            # De un profesor, qué marcó (ENTRADA o SALIDA); de un socio, si pudo pasar
            resultado = ficha.get("fichada") or ("PERMITIDO" if ficha.get("permitido") else ficha.get("resultado"))
            if ficha.get("fichadaRepetida"):
                resultado += " (ya la había marcado: no se registra otra vez)"
            # El id y no el nombre: el registro es texto plano en la PC; quién es, se ve en el panel
            self._log(f"{time.strftime('%H:%M:%S')}  Socio {r.id_socio}: {resultado} "
                      f"(puntaje {r.puntaje:.3f}{', lectura guardada' if r.a_galeria else ''})")
        except (KeyError, TypeError, AttributeError) as e:
            raise ErrorSummit(f"SUMMIT contestó algo que no se entiende al avisar un ingreso: {e!r}", 200) from None

    def tic(self, fase: str, mensaje: str, ahora: float) -> bool:
        """Desde el hilo principal: avisa el estado de la cámara y revisa si hay que recargar los vectores.
        Devuelve True si se recargaron (el motor tiene que rearmar su buscador)."""
        if ahora < self._reintentar_en:
            return False
        try:
            estado, hace = (fase, mensaje), ahora - self._estado_enviado_en
            if self._cambio_para_avisar(estado, hace) or hace >= self._cfg.estado_cada_s:
                self._cliente.estado(fase, mensaje)
                self._ultimo_estado, self._estado_enviado_en = estado, ahora
            recargo = False
            if self._galeria.version is None or ahora - self._version_consultada_en >= self._cfg.version_cada_s:
                self._version_consultada_en = ahora
                if self._galeria.version is None or self._cliente.version() != self._galeria.version:
                    self._galeria.cargar()
                    resumen = getattr(self._galeria, "resumen", None)
                    self._log(f"{time.strftime('%H:%M:%S')}  Vectores recargados: "
                              + (resumen() if resumen else f"{len(self._galeria.socios())} socios con ingreso facial"))
                    recargo = True
            self._con_conexion()
            return recargo
        except ErrorSummit as e:
            self._sin_conexion(ahora, e)
            return False

    def _cambio_para_avisar(self, estado: tuple[str, str], hace: float) -> bool:
        """El estado cambió y hay que contarlo ya. Entre las fases normales del escaneo, como mucho cada estado_minimo_s
        (el último cambio se avisa igual, en cuanto pasa ese tiempo); las demás (apagada, sin cámara...), enseguida."""
        if estado == self._ultimo_estado:
            return False
        normal = (self._ultimo_estado is not None and self._ultimo_estado[0] in FASES_DE_ESCANEO
                  and estado[0] in FASES_DE_ESCANEO)
        return not normal or hace >= self._cfg.estado_minimo_s
