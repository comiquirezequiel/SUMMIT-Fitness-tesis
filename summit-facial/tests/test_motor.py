"""El hilo de reconocimiento no se muere por un error, y anotar los puntajes nunca frena un ingreso."""
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

import numpy as np

from facial import motor as m
from facial.config import Config
from facial.decision import RECONOCIDO, Respuesta


class CamaraFalsa:
    def __init__(self):
        self._n = 0

    def leer(self):
        self._n += 1
        return self._n, np.zeros((4, 4, 3), np.uint8)


class GaleriaVacia:
    def plantillas(self):
        return {}

    def existe(self, id_socio):
        return False


def esperar(condicion, segundos=5.0):
    limite = time.monotonic() + segundos
    while time.monotonic() < limite:
        if condicion():
            return True
        time.sleep(0.01)
    return False


class TestMotor(unittest.TestCase):
    def setUp(self):
        self.carpeta = tempfile.TemporaryDirectory()
        self.addCleanup(self.carpeta.cleanup)
        self.cfg = Config()
        self.cfg.registro = str(Path(self.carpeta.name) / "registro.csv")
        self.mensajes = []
        self.respuestas = []
        with mock.patch.object(m.vision, "Detector"), mock.patch.object(m.vision.Reconocedor, "desde_config"):
            self.motor = m.Motor(self.cfg, CamaraFalsa(), GaleriaVacia(), self.respuestas.append,
                                 log=self.mensajes.append)
        self.addCleanup(self.motor.detener)

    def test_un_error_no_detiene_el_reconocimiento_y_si_sigue_recepcion_lo_ve(self):
        self.motor.detector.detectar.side_effect = ValueError("cuadro raro")
        with mock.patch.object(m, "PAUSA_TRAS_ERROR_S", 0.001):
            self.motor.iniciar()
            self.assertTrue(esperar(lambda: self.motor.estado().fase == m.FALLA))
            self.assertTrue(self.motor.vivo)
            self.motor.detector.detectar.side_effect = None
            self.motor.detector.detectar.return_value = []  # se arregló: sin nadie enfrente
            self.assertTrue(esperar(lambda: self.motor.estado().fase == m.SIN_ROSTRO))
        self.assertEqual(len(self.mensajes), 1)  # el mismo error no se anota en cada cuadro
        self.assertIn("cuadro raro", self.mensajes[0])

    def test_un_error_suelto_no_se_le_muestra_a_recepcion(self):
        veces = []

        def detectar(cuadro):
            veces.append(1)
            if len(veces) == 1:
                raise ValueError("uno solo")
            return []

        self.motor.detector.detectar.side_effect = detectar
        with mock.patch.object(m, "PAUSA_TRAS_ERROR_S", 0.001):
            self.motor.iniciar()
            self.assertTrue(esperar(lambda: len(veces) > 5))
        self.assertTrue(self.motor.vivo)
        self.assertEqual(self.motor.estado().fase, m.SIN_ROSTRO)

    def test_si_no_se_pueden_anotar_los_puntajes_no_pasa_nada(self):
        # Como con el archivo abierto en Excel: no se puede escribir
        r = Respuesta(RECONOCIDO, 7, 0.8, 0.2, 1.0, 1, 0.0, True)
        with mock.patch.object(Path, "open", side_effect=PermissionError(13, "Permission denied")):
            self.motor._registrar(r)
            self.motor._registrar(r)
        self.assertEqual(len(self.mensajes), 1)
        self.assertIn("Excel", self.mensajes[0])

    def test_olvidar_y_liberar_llegan_al_control(self):
        self.motor.detector.detectar.return_value = []
        self.motor.control = mock.Mock()
        self.motor.control.tomar_salida.return_value = None
        self.motor.olvidar(4)
        self.motor.liberar(5)
        self.motor._procesar(np.zeros((4, 4, 3), np.uint8))
        self.assertEqual(self.motor.control.olvidar.call_args.args[0], 4)
        self.motor.control.liberar.assert_called_once_with(5)


if __name__ == "__main__":
    unittest.main()
