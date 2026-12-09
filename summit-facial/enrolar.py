"""Alta facial guiada del PROTOTIPO: 5 capturas de frente, automáticas, en pocos segundos. Guarda solo los vectores.

    .venv\\Scripts\\python enrolar.py --id 1 --nombre "Nombre Apellido"
    .venv\\Scripts\\python enrolar.py --id 1 --nombre "Nombre Apellido" --reemplazar   (volver a enrolar)
    .venv\\Scripts\\python enrolar.py --listar
    .venv\\Scripts\\python enrolar.py --borrar 1
    .venv\\Scripts\\python enrolar.py --dni 30123456 --consentimiento   (fase 2: el alta queda en SUMMIT)

La persona mira de frente a la cámara. Cada captura se toma sola cuando la cara está cerca, de frente, quieta y nítida,
con una pausa corta entre una y otra. Las imágenes se descartan: quedan 384 números por captura. Cancelar: Esc.

Estas capturas son la referencia del socio. En el prototipo nunca se reemplazan solas (solo con --reemplazar); con
SUMMIT, se renuevan despacio con lecturas de sus ingresos, una por mes como mucho y nunca las 2 primeras (ver README).
Las lecturas de cada ingreso van aparte, como "recientes" (ver facial/galeria.py).
"""
import argparse
import sys
import time

import cv2
import numpy as np

from facial import pantalla as p
from facial import vision
from facial.alta import CapturasAlta, SesionCaptura, parecidos
from facial.camara import Camara
from facial.config import cargar, ruta_de
from facial.galeria import Galeria
from facial.motor import iniciar_opencv
from facial.summit import ClienteSummit, ErrorSummit, GaleriaSummit

VENTANA = "SUMMIT facial - alta"


def main():
    args = leer_argumentos()
    cfg = cargar()
    galeria = Galeria(ruta_de(cfg.galeria))

    if args.listar:
        socios = galeria.socios()
        if not socios:
            print("La galería está vacía.")
        for i, nombre in socios.items():
            altas, recientes = galeria.cantidad_plantillas(i)
            print(f"{i:>5}  {nombre}  ({altas} de alta + {recientes} recientes)")
        return 0
    if args.borrar is not None:
        if galeria.borrar(args.borrar):
            galeria.guardar()
            print(f"Socio {args.borrar} borrado de la galería (se eliminaron todos sus vectores).")
            return 0
        print(f"No hay un socio {args.borrar} en la galería.")
        return 1
    if args.dni:
        return alta_en_summit(cfg, args.dni, args.consentimiento)
    if args.id is None or not args.nombre:
        print("Faltan --id y --nombre (o usá --dni, --listar o --borrar).")
        return 2
    if galeria.existe(args.id) and not args.reemplazar:
        print(f"El socio {args.id} ya está enrolado ({galeria.nombre(args.id)}). Para volver a enrolarlo: --reemplazar")
        return 1

    iniciar_opencv(cfg)
    vectores = capturar(cfg, cfg.capturas_alta)
    if vectores is None:
        return 1
    avisar_parecidos(cfg, galeria, vectores, excluir=args.id)

    galeria.enrolar(args.id, args.nombre, vectores)
    galeria.guardar()
    print(f"Listo: {args.nombre} enrolado con {len(vectores)} vectores de frente (no se guardó ninguna imagen).")
    return 0


def alta_en_summit(cfg, dni: str, consentimiento: bool) -> int:
    """Fase 2: el alta queda en SUMMIT (cifrada) y no en el archivo local."""
    if not consentimiento:
        print("Falta --consentimiento: el socio tiene que haber firmado el consentimiento para el ingreso facial "
              "(dato biométrico, Ley 25.326). Sin él no se lo puede enrolar; puede seguir entrando con el DNI.")
        return 2
    try:
        cliente = ClienteSummit(cfg.summit_url, cfg.summit_token)
        galeria = GaleriaSummit(cliente)
        galeria.cargar()
    except ErrorSummit as e:
        print(e)
        return 1

    iniciar_opencv(cfg)
    vectores = capturar(cfg, cfg.capturas_alta)
    if vectores is None:
        return 1
    try:
        resp = cliente.alta(dni, vectores, True)
    except ErrorSummit as e:
        print(f"SUMMIT no aceptó el alta: {e}")
        return 1
    avisar_parecidos(cfg, galeria, vectores, excluir=int(resp["idUsuario"]))
    print(f"Listo: {resp['nombre']} quedó enrolado en SUMMIT con {resp['capturas']} vectores de frente (cifrados; "
          "no se guardó ninguna imagen). El servicio de la cámara lo carga solo en unos segundos.")
    return 0


def avisar_parecidos(cfg, galeria, vectores, excluir: int):
    """El socio nuevo se parece mucho a otro ya enrolado: el sistema podría confundirlos."""
    for i, s in parecidos(cfg, galeria.plantillas(), vectores, excluir):
        print(f"AVISO: se parece a {galeria.nombre(i)} (similitud {s:.2f}). Conviene revisar que el sistema los "
              "distinga bien.")


def capturar(cfg, cantidad: int) -> list[np.ndarray] | None:
    """Las capturas del alta, todas parecidas entre sí (ver facial/alta.py), o None si se canceló o no se logró."""
    capturas = tomar_capturas(cfg, cantidad)
    if capturas is None:
        print("Alta cancelada: no se guardó nada.")
        return None
    if not capturas.completa:
        print(f"No se logró un alta pareja ({capturas.rechazos_totales} capturas salieron distintas de las demás). "
              "No se guardó nada: mejorá la luz de frente, que no haya contraluz, y probá de nuevo.")
        return None
    minima, promedio = capturas.resumen()
    print(f"Similitud entre capturas: mínima {minima:.2f}, promedio {promedio:.2f}"
          + (f" ({capturas.rechazos_totales} se repitieron por salir distintas)" if capturas.rechazos_totales else ""))
    return capturas.vectores


def tomar_capturas(cfg, cantidad: int) -> CapturasAlta | None:
    detector = vision.Detector(ruta_de(cfg.modelo_deteccion), cfg)
    reconocedor = vision.Reconocedor.desde_config(cfg)
    camara = Camara(cfg.indice_camara, cfg.backend_camara, cfg.ancho_camara, cfg.alto_camara)
    camara.iniciar()
    cv2.namedWindow(VENTANA, cv2.WINDOW_NORMAL)
    cv2.resizeWindow(VENTANA, 960, 720)

    sesion = SesionCaptura(cfg, detector, reconocedor, cantidad)
    ultimo = -1
    try:
        while not sesion.terminada:
            tecla = cv2.waitKey(1) & 0xFF
            if tecla == 27 or cv2.getWindowProperty(VENTANA, cv2.WND_PROP_VISIBLE) < 1:
                return None
            numero, cuadro = camara.leer()
            if cuadro is None or numero == ultimo:
                if camara.falla:
                    print("La cámara dejó de entregar imágenes.")
                    return None
                time.sleep(0.005)
                continue
            ultimo = numero
            ahora = time.monotonic()
            paso = sesion.procesar(cuadro, ahora)
            cv2.imshow(VENTANA, p.dibujar_captura(p.espejar(cuadro), sesion, paso, ahora))
        return sesion.capturas
    finally:
        camara.detener()
        cv2.destroyAllWindows()


def leer_argumentos():
    a = argparse.ArgumentParser(description="Alta facial del prototipo (guarda solo vectores).")
    a.add_argument("--id", type=int, help="id del socio (en la fase 2 será el id de SUMMIT)")
    a.add_argument("--nombre", help="nombre y apellido")
    a.add_argument("--reemplazar", action="store_true", help="volver a enrolar a un socio ya enrolado")
    a.add_argument("--listar", action="store_true", help="mostrar los socios enrolados")
    a.add_argument("--borrar", type=int, metavar="ID", help="borrar todos los vectores de un socio")
    a.add_argument("--dni", help="fase 2: enrolar en SUMMIT al socio con este DNI (en vez del archivo local). El alta de "
                                "un profesor la hace el administrador desde el panel")
    a.add_argument("--consentimiento", action="store_true",
                   help="el socio firmó el consentimiento para el ingreso facial (obligatorio con --dni)")
    return a.parse_args()


if __name__ == "__main__":
    sys.exit(main())
