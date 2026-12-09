"""Fase 2: el servicio de la cámara conectado a SUMMIT. Corre sin ventana en la PC de recepción.

    .venv\\Scripts\\python servicio.py              (sin ventana: la ficha aparece en el panel de SUMMIT)
    .venv\\Scripts\\python servicio.py --ventana    (además muestra lo que ve la cámara, para probar)

Carga los vectores de SUMMIT y mira la cámara. Cuando reconoce a un socio se lo avisa al backend, que aplica las mismas
reglas que con el DNI, registra el ingreso y muestra la ficha en "Control de acceso". Cuando reconoce a un profesor, el
backend marca su entrada o su salida, igual que con el DNI. Si no reconoce a la persona no avisa nada: recepción le pide
el DNI. Si SUMMIT no recibe un ingreso, lo reintenta. Cada pocos segundos le cuenta a SUMMIT que la cámara sigue andando
y revisa si hubo altas o bajas.
Además atiende lo que le piden desde el panel: el alta facial de un socio o de un profesor (ver facial/pedidos.py).
Mientras tanto, el reconocimiento queda en pausa. Con el botón de la cámara del panel, recepción la apaga (el servicio
suelta la cámara y deja de reconocer, pero sigue corriendo) y la vuelve a prender; apagada, si piden un alta, la prende
solo para eso y la vuelve a soltar. Si SUMMIT deja de responder (se cerró el backend), también la suelta hasta que
vuelva. Cuando abren "Foto del socio" en el panel, le presta la cámara al navegador (la suelta hasta que cierran esa
ventana): así recepción la ve en vivo. Y si recepción anula un ingreso, esa persona se puede volver a registrar en
cuanto sale de cuadro y vuelve.

Necesita en config.local.json: {"summit_token": "<el mismo FACIAL_TOKEN del backend>"} (y summit_url si el backend no
está en http://localhost:8080). Salir: Ctrl+C (o Esc en la ventana).
"""
import argparse
import socket
import sys
import time

import cv2
import numpy as np

from facial import pantalla as p
from facial import pedidos
from facial.alta import SesionCaptura, parecidos
from facial.camara import Camara
from facial.config import cargar
from facial.motor import DESCANSO, Motor, iniciar_opencv
from facial.registro import RegistroDiario
from facial.summit import ClienteSummit, ErrorSummit, GaleriaSummit, PuenteSummit

VENTANA = "SUMMIT facial - servicio"
SIN_CAMARA = "SIN_CAMARA"  # estado que ve recepción: el servicio anda pero la cámara no
APAGADA = "APAGADA"  # recepción la apagó desde el panel: la cámara queda libre
INICIANDO = "INICIANDO"  # abriendo la cámara


def main():
    a = argparse.ArgumentParser(description="Servicio de la cámara conectado a SUMMIT.")
    a.add_argument("--ventana", action="store_true", help="mostrar lo que ve la cámara (para probar)")
    a.add_argument("--registro", metavar="ARCHIVO",
                   help="escribir lo que pasa en este archivo (lo usa el arranque automático, que no tiene consola)")
    args = a.parse_args()
    if args.registro:
        redirigir_salida(args.registro)

    cfg = cargar()
    cerrojo = una_sola_instancia(cfg.puerto_instancia)
    if cerrojo is None:
        print(f"{ahora_texto()}  Ya hay un servicio de la cámara andando en esta PC: no se abre otro.")
        return 0
    try:
        cliente = ClienteSummit(cfg.summit_url, cfg.summit_token)
    except ErrorSummit as e:
        print(e)
        return 2
    galeria = GaleriaSummit(cliente)
    esperar_summit(galeria, cfg.summit_url)
    print(f"{ahora_texto()}  {galeria.resumen()}. Cámara {cfg.indice_camara} ({cfg.backend_camara}).")

    iniciar_opencv(cfg)
    puente = PuenteSummit(cliente, galeria, cfg)
    camara = motor = None
    try:
        # Los modelos se cargan antes de abrir la cámara: con la cámara apagada desde el panel igual se pueden hacer altas
        motor = Motor(cfg, None, galeria, puente.responder)
        # El primer aviso trae si recepción dejó la cámara apagada desde el panel: entonces no se la abre
        puente.tic(INICIANDO, "Abriendo la cámara", time.monotonic())
        camara = abrir_segun_panel(cfg, puente, cliente, motor, args.ventana)
        motor.cambiar_camara(camara)
        motor.iniciar()
        if args.ventana:
            import prototipo  # solo para dibujar
            cv2.namedWindow(VENTANA, cv2.WINDOW_NORMAL)
            cv2.resizeWindow(VENTANA, 800, 600)
        print(f"{ahora_texto()}  Listo. Ctrl+C para salir.")

        ultimo = -1
        while True:
            if camara.falla:
                # Se desenchufó, la tomó otro programa o Windows la suspendió: se reintenta sin cerrar el servicio
                print(f"{ahora_texto()}  La cámara dejó de entregar imágenes.")
                camara = cambiar_camara(cfg, puente, cliente, motor, camara, args.ventana)
                continue
            if not motor.vivo:  # no debería pasar (un error en un cuadro no lo detiene), pero que no quede sin reconocer
                print(f"{ahora_texto()}  El reconocimiento se había detenido: se lo arranca de nuevo.")
                motor.iniciar()
            e = motor.estado()
            ahora = time.monotonic()
            if puente.tic(e.fase, "" if e.fase == DESCANSO else e.mensaje, ahora):
                motor.recargar()
            pedido = puente.pedido_pendiente(ahora)
            olvidar(puente, motor)
            reintentar(puente, motor, ahora)
            if pedido:
                motor.pausar()
                try:
                    atender_pedido(pedido, cfg, camara, motor, cliente, puente, args.ventana)
                finally:
                    motor.reanudar()
                continue
            if hay_que_soltarla(puente, ahora):
                # Recepción la apagó con el botón del panel, o SUMMIT no responde: se suelta la cámara hasta que vuelva
                camara = cambiar_camara(cfg, puente, cliente, motor, camara, args.ventana)
                continue
            if not args.ventana:
                time.sleep(0.2)
                continue
            numero, cuadro = camara.leer()
            if cuadro is not None and numero != ultimo:
                ultimo = numero
                cv2.imshow(VENTANA, prototipo.dibujar(p.espejar(cuadro), e, galeria.socios(), cfg))
            if cv2.waitKey(15) & 0xFF == 27 or cv2.getWindowProperty(VENTANA, cv2.WND_PROP_VISIBLE) < 1:
                return 0
    except KeyboardInterrupt:
        return 0
    finally:
        if motor:
            motor.detener()
        if camara:
            camara.detener()
        if args.ventana:
            cv2.destroyAllWindows()
        try:
            cliente.estado("APAGADO", "")
        except ErrorSummit:
            pass
        cerrojo.close()


REINTENTO_CAMARA_S = 10


def olvidar(puente: PuenteSummit, motor: Motor):
    """Recepción anuló el ingreso de estos socios: si salen de cuadro y vuelven, se los registra de nuevo."""
    for id_socio in puente.olvidados():
        print(f"{ahora_texto()}  Recepción anuló el ingreso del socio {id_socio}: si sale de cuadro y vuelve, se lo "
              "registra de nuevo.")
        motor.olvidar(id_socio)


def reintentar(puente: PuenteSummit, motor: Motor, ahora: float):
    """Los ingresos que SUMMIT no recibió: se vuelven a avisar. A quien no se pudo registrar se lo libera, para que la
    cámara lo tome de nuevo si sigue enfrente."""
    for id_socio in puente.reintentar(ahora):
        motor.liberar(id_socio)


def cambiar_camara(cfg, puente: PuenteSummit, cliente: ClienteSummit, motor: Motor, camara: Camara,
                   ventana: bool) -> Camara:
    """Suelta la cámara y vuelve a abrir una cuando se pueda y recepción la quiera prendida. Mientras tanto el
    reconocimiento queda en pausa."""
    motor.pausar()
    camara.detener()
    nueva = abrir_segun_panel(cfg, puente, cliente, motor, ventana)
    motor.cambiar_camara(nueva)
    motor.recargar()  # mientras estuvo apagada pudo haber altas o bajas
    motor.reanudar()
    return nueva


def hay_que_soltarla(puente: PuenteSummit, ahora: float) -> bool:
    """Recepción la apagó (o la prestó para una foto), o SUMMIT no responde hace un rato: sin backend no se puede
    registrar a nadie, así que la webcam queda libre (y su luz apagada) hasta que vuelva."""
    return not puente.encendida or puente.sin_summit(ahora)


def abrir_segun_panel(cfg, puente: PuenteSummit, cliente: ClienteSummit, motor: Motor, ventana: bool) -> Camara:
    """Abre la cámara, salvo que recepción la haya apagado desde el panel (o que SUMMIT no responda): entonces espera. El
    motor tiene que estar en pausa (o sin arrancar): si mientras tanto piden un alta, se usan su detector y su
    reconocedor."""
    while True:
        if hay_que_soltarla(puente, time.monotonic()):
            esperar_encendido(cfg, puente, cliente, motor, ventana)
            puente.tic(INICIANDO, "Abriendo la cámara", time.monotonic())
        camara = abrir_camara(cfg, puente)
        if camara is not None:
            return camara


def esperar_encendido(cfg, puente: PuenteSummit, cliente: ClienteSummit, motor: Motor, ventana: bool):
    """La cámara queda libre: recepción la apagó con el botón del panel, o la prestó para sacar una foto (el navegador la
    abre y se ve en vivo), o SUMMIT no responde. El servicio sigue avisando que está vivo hasta que la vuelvan a querer
    prendida (o hasta que SUMMIT vuelva). Si apagada piden un alta facial, la prende solo para eso."""
    motivo = None
    while hay_que_soltarla(puente, time.monotonic()):
        sin_summit = puente.sin_summit(time.monotonic())
        actual = ("Sin conexión con SUMMIT" if sin_summit else "Cámara prestada para una foto" if puente.prestada
                  else "Cámara apagada desde el panel")
        if actual != motivo:
            motivo = actual
            print(f"{ahora_texto()}  {motivo}: queda libre hasta que "
                  f"{'SUMMIT vuelva a responder' if sin_summit else 'la vuelvan a prender'}.")
            if ventana:
                cuadro = np.zeros((480, 640, 3), np.uint8)
                p.texto(cuadro, motivo, 120, 240, 0.8, p.BLANCO, 2)
                cv2.imshow(VENTANA, cuadro)
        puente.tic(APAGADA, motivo, time.monotonic())
        pedido = puente.pedido_pendiente(time.monotonic())
        olvidar(puente, motor)
        reintentar(puente, motor, time.monotonic())
        if pedido and puente.prestada:
            # No debería llegar (SUMMIT no entrega altas con la cámara prestada): que recepción no se quede esperando
            try:
                cliente.fallar(pedido["id"], "La cámara de recepción está en uso para una foto: esperá a que cierren "
                                             "esa ventana")
            except ErrorSummit:
                pass
        elif pedido:
            alta_con_la_camara_apagada(pedido, cfg, puente, cliente, motor, ventana)
            motivo = None  # se vuelve a avisar (y a dibujar) que quedó apagada
            continue
        if ventana:
            cv2.waitKey(200)
        else:
            time.sleep(0.2)
    print(f"{ahora_texto()}  Cámara prendida de nuevo.")


def alta_con_la_camara_apagada(pedido, cfg, puente: PuenteSummit, cliente: ClienteSummit, motor: Motor,
                               ventana: bool):
    """Recepción pidió un alta facial con la cámara apagada: se la prende solo para el alta (el reconocimiento sigue
    apagado) y después se la vuelve a soltar."""
    print(f"{ahora_texto()}  Se prende la cámara solo para el alta facial del socio {pedido.get('idUsuario')}.")
    camara, motivo = abrir_una_vez(cfg)
    if camara is None:
        print(f"{ahora_texto()}  {motivo.rstrip('.')}: no se pudo hacer el alta.")
        try:
            cliente.fallar(pedido["id"], "La cámara de recepción no responde: revisá que esté enchufada y que no la "
                                         "esté usando otro programa")
        except ErrorSummit:
            pass
        return
    try:
        atender_pedido(pedido, cfg, camara, motor, cliente, puente, ventana)
    finally:
        camara.detener()
        print(f"{ahora_texto()}  Cámara apagada de nuevo.")


def abrir_una_vez(cfg) -> tuple[Camara | None, str]:
    """Abre la cámara y espera hasta 5 segundos a que entregue una imagen. Devuelve (cámara, "") o (None, motivo)."""
    camara = Camara(cfg.indice_camara, cfg.backend_camara, cfg.ancho_camara, cfg.alto_camara)
    try:
        camara.iniciar()
        limite = time.monotonic() + 5
        while time.monotonic() < limite and not camara.falla:
            if camara.leer()[1] is not None:
                return camara, ""
            time.sleep(0.1)
        camara.detener()
        return None, "La cámara no entrega imágenes"
    except RuntimeError as e:
        return None, str(e)


def abrir_camara(cfg, puente: PuenteSummit) -> Camara | None:
    """Abre la cámara y espera a que entregue imágenes. Si no se puede (no está conectada, la usa otro programa), le
    avisa a SUMMIT ("la cámara no responde") y reintenta cada REINTENTO_CAMARA_S segundos, sin cerrarse: así el arranque
    automático sobrevive a una cámara desenchufada o a una PC que despierta de la suspensión. Devuelve None si
    mientras tanto recepción la apagó desde el panel."""
    avisado = False
    while True:
        camara, motivo = abrir_una_vez(cfg)
        if camara is not None:
            if avisado:
                print(f"{ahora_texto()}  Cámara recuperada.")
            return camara
        if not avisado:
            print(f"{ahora_texto()}  {motivo.rstrip('.')}. Se reintenta cada {REINTENTO_CAMARA_S} s.")
            avisado = True
        fin = time.monotonic() + REINTENTO_CAMARA_S
        while time.monotonic() < fin:
            puente.tic(SIN_CAMARA, "La cámara no responde: revisá que esté conectada", time.monotonic())
            if hay_que_soltarla(puente, time.monotonic()):
                return None
            time.sleep(1)


def una_sola_instancia(puerto: int):
    """Un socket en un puerto fijo de esta PC: si ya está tomado, hay otro servicio andando (por ejemplo, el arranque
    automático y alguien que lo abrió a mano). Devuelve el socket, que hay que mantener abierto, o None."""
    cerrojo = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        cerrojo.bind(("127.0.0.1", puerto))
    except OSError:
        cerrojo.close()
        return None
    return cerrojo



def redirigir_salida(ruta: str):
    """Sin consola (arranque automático con pythonw) lo que se imprime se perdería: va a un archivo, uno por día, que
    se conserva 30 días (facial/registro.py)."""
    salida = RegistroDiario(ruta)
    sys.stdout = sys.stderr = salida


def ahora_texto() -> str:
    return time.strftime("%Y-%m-%d %H:%M:%S")


def atender_pedido(pedido, cfg, camara, motor, cliente, puente: PuenteSummit, ventana: bool):
    """Recepción pidió un alta facial desde el panel. El reconocimiento tiene que estar en pausa (o sin arrancar): se
    usan su detector y su reconocedor."""
    # En el registro va el id, no el nombre: el registro es un archivo de texto en la PC (Ley 25.326)
    print(f"{time.strftime('%H:%M:%S')}  Pedido de recepción: alta facial del socio {pedido.get('idUsuario')}")
    ultimo = [-1]

    def leer_cuadro():
        numero, cuadro = camara.leer()
        if cuadro is None or numero == ultimo[0]:
            time.sleep(0.005)
            return None
        ultimo[0] = numero
        return cuadro

    def dibujar(cuadro, paso, ahora):
        cv2.imshow(VENTANA, p.dibujar_captura(p.espejar(cuadro), sesion, paso, ahora))
        cv2.waitKey(1)

    sesion = SesionCaptura(cfg, motor.detector, motor.reconocedor, cfg.capturas_alta)
    try:
        resultado = pedidos.atender(pedido, cliente, sesion, leer_cuadro, al_dibujar=dibujar if ventana else None,
                                    buscar_parecidos=lambda vectores: parecidos(
                                        cfg, motor.plantillas(), vectores, excluir=pedido.get("idUsuario")))
        print(f"{time.strftime('%H:%M:%S')}  Pedido de recepción: {resultado}")
        if resultado == pedidos.LISTO:
            puente.recargar_galeria()  # alta nueva: se recarga en el próximo tic
    finally:
        puente.reenviar_estado()  # SUMMIT lo ve haciendo el alta hasta que le llega el estado de nuevo


def esperar_summit(galeria: GaleriaSummit, url: str):
    """Al prender la PC el servicio puede arrancar antes que el backend: espera hasta que responda."""
    avisado = False
    while True:
        try:
            galeria.cargar()
            return
        except ErrorSummit as e:
            if e.estado in (401, 503):  # token mal puesto o ingreso facial apagado: esperar no lo arregla
                print(e)
                sys.exit(2)
            if not avisado:
                print(f"Esperando a SUMMIT en {url} ... ({e})")
                avisado = True
            time.sleep(3)


if __name__ == "__main__":
    sys.exit(main())
