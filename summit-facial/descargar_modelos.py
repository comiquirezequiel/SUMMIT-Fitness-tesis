"""Descarga los modelos (no van en el repositorio) y verifica que sean exactamente los probados: YuNet y SFace de
OpenCV Zoo, y face-reidentification-retail-0095 de Intel (Open Model Zoo, formato OpenVINO: un .xml y un .bin).

    .venv\\Scripts\\python descargar_modelos.py
"""
import hashlib
import sys
import urllib.request

from facial.config import ruta_de

ZOO = "https://github.com/opencv/opencv_zoo/raw/main/models"
INTEL = ("https://storage.openvinotoolkit.org/repositories/open_model_zoo/2023.0/models_bin/1/"
         "face-reidentification-retail-0095/FP32")
MODELOS = {
    # archivo: (url, sha256, licencia)
    "face_detection_yunet_2023mar.onnx": (
        f"{ZOO}/face_detection_yunet/face_detection_yunet_2023mar.onnx",
        "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4", "MIT"),
    "face_recognition_sface_2021dec.onnx": (
        f"{ZOO}/face_recognition_sface/face_recognition_sface_2021dec.onnx",
        "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79", "Apache 2.0"),
    # El sha256 se calculó sobre los archivos que coincidieron con el SHA-384 publicado en su model.yml
    "face-reidentification-retail-0095.xml": (
        f"{INTEL}/face-reidentification-retail-0095.xml",
        "6cf60c341452155e35c467510c6c50a96ade5b2bd8f88c5a90902e905d8a80c3", "Apache 2.0"),
    "face-reidentification-retail-0095.bin": (
        f"{INTEL}/face-reidentification-retail-0095.bin",
        "21319b95e54181857f99e22dc32ec89770eca2969a1432cfa1594bffc94edd62", "Apache 2.0"),
}


def sha256(ruta) -> str:
    h = hashlib.sha256()
    with open(ruta, "rb") as f:
        for bloque in iter(lambda: f.read(1 << 20), b""):
            h.update(bloque)
    return h.hexdigest()


def main():
    carpeta = ruta_de("modelos")
    carpeta.mkdir(exist_ok=True)
    errores = 0
    for archivo, (url, esperado, licencia) in MODELOS.items():
        destino = carpeta / archivo
        if destino.exists() and sha256(destino) == esperado:
            print(f"OK (ya estaba)  {archivo}  [{licencia}]")
            continue
        print(f"Descargando     {archivo} ...")
        temporal = destino.with_suffix(".parcial")
        urllib.request.urlretrieve(url, temporal)
        if sha256(temporal) != esperado:
            temporal.unlink()
            print(f"ERROR: {archivo} no coincide con el verificado (sha256). No se guardó.")
            errores += 1
            continue
        temporal.replace(destino)
        print(f"OK              {archivo}  [{licencia}]")
    return 1 if errores else 0


if __name__ == "__main__":
    sys.exit(main())
