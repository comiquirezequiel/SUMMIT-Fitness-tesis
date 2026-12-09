"""Parámetros configurables del reconocimiento facial.

Los valores por defecto son el punto de partida propuesto en el análisis. Hay que calibrarlos con datos reales y
con la cámara definitiva del gimnasio: los que salgan de una cámara de notebook no sirven para otra cámara.

Para cambiarlos sin tocar el código se crea `config.local.json` en la carpeta summit-facial con solo las claves a
reemplazar, por ejemplo: {"umbral_acceso": 0.5, "indice_camara": 1}
"""
import json
from dataclasses import dataclass, fields
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent


@dataclass
class Config:
    # --- Cámara ---
    indice_camara: int = 0
    # msmf: con la cámara de la notebook de pruebas dio 29 cuadros por segundo y dshow solo 10.
    # Si la cámara del gimnasio no abre con msmf, probar "dshow" o "auto".
    backend_camara: str = "msmf"
    ancho_camara: int = 640
    alto_camara: int = 480

    # --- Detección (YuNet) ---
    ancho_deteccion: int = 320  # YuNet corre sobre el cuadro achicado a este ancho
    confianza_deteccion: float = 0.8
    nms_deteccion: float = 0.3
    fps_deteccion_max: float = 15.0  # sin nadie enfrente no hace falta más: deja la CPU para SUMMIT
    hilos_opencv: int = 2

    # --- Reconocimiento (SFace + Intel-0095, ver vision.py) ---
    # Desde el 23/11/2026 cada cara pasa por SFace y por el modelo de Intel, y se promedian las dos similitudes. En LFW con
    # 1.680 socios (comparacion-modelos-faciales, informe.md, "Tercera ronda"): reconoce al 97,0 % en vez del 95,0 % de
    # SFace solo, con la misma cantidad de desconocidos que pasan; el cuadro tarda unos 4 ms más.
    # Truco del espejo: cada reconocedor suma el vector de la misma cara espejada. Con SFace solo subía de 95,0 a 95,9 %;
    # con los dos juntos casi no suma (97,0 -> 97,2 %) y SFace tarda el doble. Apagado.
    espejo: bool = False

    # --- Calidad mínima del rostro para reconocer (medida en el cuadro de la cámara) ---
    ancho_min_rostro: int = 120
    giro_max: float = 0.25  # desvío de la nariz respecto del centro de los ojos, en distancias entre ojos
    inclinacion_max_grados: float = 15.0
    movimiento_max: float = 0.05  # desplazamiento del centro entre cuadros, en anchos de rostro
    cuadros_quieto: int = 3
    nitidez_min: float = 40.0  # varianza del Laplaciano sobre la cara alineada (a calibrar con la cámara)
    brillo_min: float = 50.0
    brillo_max: float = 210.0

    # --- Escaneo y decisión (sin tiempo mínimo ni máximo: ver decision.py) ---
    # Puntaje alto: con un solo cuadro que lo supere (y le saque margen_min al segundo) se responde en el acto.
    # Los umbrales de acá salen de traducir los que se usaban con SFace solo al valor que da el mismo riesgo con SFace +
    # Intel (comparacion-modelos-faciales, umbrales_union.py). Con SFace solo era 0,70: en LFW, contra 1.680 socios y en
    # 11.553 intentos falsos (desconocidos, y socios buscados sin su propia alta), pasaban 3 y se reconocía en una sola
    # foto al 40,5 % de los socios. Con 0,72 pasan 2 y se reconoce al 34,2 % (los demás, por el promedio de la ventana).
    # Más bajo, pasan más desconocidos: como el escaneo sigue mientras la persona esté enfrente, cada cuadro es una
    # oportunidad de error
    umbral_inmediato: float = 0.72
    ventana_s: float = 1.0  # si no hay puntaje alto, se promedian los cuadros de este último tramo (ventana móvil)
    cuadros_min: int = 4  # el promedio necesita al menos estos cuadros dentro de la ventana
    mayoria_min: float = 0.6  # el elegido tiene que salir primero en esta fracción de los cuadros de la ventana
    # Promedio mínimo para responder. Si nunca lo alcanza, no se responde nada mientras la persona siga enfrente: para
    # recepción, sin respuesta quiere decir que no es socio (o que la cámara no lo distingue)
    # Con SFace solo era 0,45. Con 0,44, en LFW pasan 51 de 4.069 desconocidos (con SFace, 59) y se reconoce al 97,1 %
    # de los socios (con SFace, 95,5 %)
    umbral_acceso: float = 0.44
    # Ventaja mínima sobre el segundo candidato (en el cuadro suelto y en el promedio). Igual que con SFace solo: de 0,03 a
    # 0,10 cambia menos de 0,4 puntos de socios reconocidos
    margen_min: float = 0.08
    rostro_perdido_s: float = 0.5  # sin un rostro válido durante este tiempo la persona se fue: el escaneo termina

    # --- Después de una respuesta ---
    pausa_socio_s: float = 60.0  # el mismo socio no se registra de nuevo dentro de este tiempo (no es un bloqueo)
    # Recepción anuló el ingreso: ese socio se vuelve a registrar recién cuando no hubo nadie en cuadro este tiempo (si
    # la cámara se equivocó y la persona sigue enfrente, no se la vuelve a tomar por el mismo socio)
    salir_de_cuadro_s: float = 1.0
    espera_tras_respuesta_s: float = 1.0  # tiempo sin escanear después de responder (ahorra CPU)

    # --- Galería: lecturas recientes que se suman a las fotos de alta ---
    recientes_max: int = 5  # cada lectura nueva reemplaza a la más vieja (0 = no guardar lecturas)
    # Más alto que umbral_acceso: solo entran lecturas sin dudas. Con SFace solo era 0,55; 0,53 deja pasar los mismos
    # desconocidos en LFW
    umbral_galeria: float = 0.53

    # --- Alta ---
    capturas_alta: int = 5  # todas de frente
    # Cada captura tiene que parecerse a las otras al menos esto (ver alta.py). Igual que con SFace solo: en LFW deja
    # por debajo la misma fracción de pares de fotos de la misma persona (14 %)
    consistencia_alta_min: float = 0.60
    segundos_por_captura_alta: float = 8.0  # pasado este tiempo acepta la tolerancia de giro del reconocimiento
    # Avisa si el nuevo socio se parece tanto a otro ya enrolado. Con SFace solo era 0,40; 0,365 avisa por la misma
    # cantidad de socios en LFW
    umbral_parecido_alta: float = 0.365

    # --- SUMMIT (servicio.py y enrolar.py --dni) ---
    summit_url: str = "http://localhost:8080"
    # El mismo valor que FACIAL_TOKEN en el backend. Va en config.local.json, nunca en el código ni en git
    summit_token: str = ""
    estado_cada_s: float = 5.0  # cada cuánto se le confirma a SUMMIT que la cámara sigue andando
    # Si SUMMIT no responde durante este tiempo (se cerró o se está reiniciando el backend), se suelta la cámara: no tiene
    # sentido reconocer si no se puede registrar a nadie. Se la vuelve a tomar sola cuando SUMMIT responde
    soltar_sin_summit_s: float = 10.0
    # Entre un aviso de estado y el siguiente mientras se escanea (sin cara, acomodándose, escaneando, descanso): si la
    # persona se mueve, el estado cambia varias veces por segundo y cada cambio son pedidos del programa y de cada panel
    estado_minimo_s: float = 0.5
    # Un ingreso que no se pudo avisar (SUMMIT no respondió, o estaba ocupado) se reintenta durante este tiempo
    reintentar_ingreso_s: float = 15.0
    version_cada_s: float = 5.0  # cada cuánto se pregunta si cambiaron los vectores (altas, bajas)
    puerto_instancia: int = 47811  # puerto local que toma el servicio para que no haya dos andando a la vez

    # --- Archivos (relativos a la carpeta summit-facial) ---
    modelo_deteccion: str = "modelos/face_detection_yunet_2023mar.onnx"
    modelo_reconocimiento: str = "modelos/face_recognition_sface_2021dec.onnx"
    modelo_reconocimiento_intel: str = "modelos/face-reidentification-retail-0095.xml"  # con su .bin al lado
    galeria: str = "datos/galeria_prototipo.json"
    registro: str = "datos/registro_prototipo.csv"


def cargar(ruta: Path | None = None) -> Config:
    """Valores por defecto, reemplazados por los de config.local.json si existe."""
    ruta = ruta or RAIZ / "config.local.json"
    cfg = Config()
    if ruta.exists():
        datos = json.loads(ruta.read_text(encoding="utf-8"))
        validos = {f.name for f in fields(Config)}
        desconocidas = sorted(set(datos) - validos)
        if desconocidas:
            raise ValueError(f"Claves desconocidas en {ruta.name}: {', '.join(desconocidas)}")
        for clave, valor in datos.items():
            setattr(cfg, clave, type(getattr(cfg, clave))(valor))
    return cfg


def ruta_de(relativa: str) -> Path:
    return RAIZ / relativa
