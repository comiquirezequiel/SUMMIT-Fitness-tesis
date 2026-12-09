"""Pedidos del panel al servicio de la cámara (fase 4): el alta facial de un socio (la pide recepción) o de un profesor
(la pide el administrador).

El servicio tiene la cámara (un solo programa puede usarla) y es el que calcula los vectores, así que el panel no la
abre: deja el pedido en SUMMIT, el servicio lo toma, pausa el reconocimiento, guía al socio cuadro por cuadro
(SesionCaptura) y le va contando a SUMMIT cómo sigue para que recepción lo vea. Al terminar manda los vectores (y la
captura más de frente, por si recepción la quiere como foto) y quiénes de los ya enrolados tienen una cara parecida. La
foto del socio sola la saca el navegador: el servicio le presta la cámara (servicio.esperar_encendido).
"""
import math
import time

from .summit import ErrorSummit

TIEMPO_MAXIMO_S = 60.0
AVISAR_CADA_S = 2.0  # aunque el mensaje no cambie: SUMMIT da por caído un pedido sin noticias

LISTO = "LISTO"
ERROR = "ERROR"
CANCELADO = "CANCELADO"


def atender(pedido: dict, cliente, sesion, leer_cuadro, reloj=time.monotonic, tiempo_max=TIEMPO_MAXIMO_S,
            al_dibujar=None, log=print, buscar_parecidos=None) -> str:
    """Atiende un pedido hasta terminarlo. leer_cuadro() devuelve el próximo cuadro de la cámara o None si todavía no
    hay uno nuevo. buscar_parecidos(vectores) devuelve los (id, similitud) de las otras personas enroladas con una cara
    parecida. Devuelve LISTO, ERROR (no se logró y se le avisó a SUMMIT) o CANCELADO (recepción lo canceló o se perdió
    la conexión)."""
    id_pedido = pedido["id"]
    total = sesion.capturas.cantidad
    inicio = reloj()
    ultimo_mensaje, avisado_en = None, -math.inf
    try:
        while not sesion.terminada:
            ahora = reloj()
            if ahora - inicio > tiempo_max:
                cliente.fallar(id_pedido, "Se acabó el tiempo: que la persona se acerque y mire de frente a la cámara, "
                                          "con buena luz, y probá de nuevo")
                return ERROR
            cuadro = leer_cuadro()
            if cuadro is None:
                continue
            paso = sesion.procesar(cuadro, ahora)
            mensaje = sesion.aviso if sesion.aviso_activo(ahora) else paso.mensaje
            if mensaje != ultimo_mensaje or ahora - avisado_en >= AVISAR_CADA_S:
                cliente.progreso(id_pedido, mensaje, len(sesion.capturas.vectores), total)
                ultimo_mensaje, avisado_en = mensaje, ahora
            if al_dibujar:
                al_dibujar(cuadro, paso, ahora)
        if not sesion.completa:
            cliente.fallar(id_pedido, "No se logró un alta pareja: las capturas salían distintas entre sí. Mejorá la "
                                      "luz de frente (sin contraluz) y probá de nuevo")
            return ERROR
        parecidos = buscar_parecidos(sesion.capturas.vectores) if buscar_parecidos else []
        cliente.completar_alta(id_pedido, sesion.capturas.vectores, sesion.foto, parecidos)
        return LISTO
    except ErrorSummit as e:
        log(f"{time.strftime('%H:%M:%S')}  Pedido de recepción interrumpido: {e}")
        return CANCELADO
