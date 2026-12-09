"""El registro del servicio: un archivo por día y nada de más de 30 días."""
import os
import tempfile
import time
import unittest
from datetime import date, timedelta
from pathlib import Path

from facial.registro import RegistroDiario


class RegistroDiarioTest(unittest.TestCase):

    def setUp(self):
        self.carpeta = tempfile.TemporaryDirectory()
        self.ruta = Path(self.carpeta.name) / "camara.log"
        self.dia = date(2026, 11, 27)

    def tearDown(self):
        self.carpeta.cleanup()

    def registro(self):
        return RegistroDiario(self.ruta, dias=30, hoy=lambda: self.dia)

    def test_al_cambiar_el_dia_se_archiva_con_la_fecha(self):
        r = self.registro()
        r.write("lunes\n")
        self.dia += timedelta(days=1)
        r.write("martes\n")
        r.close()
        self.assertEqual((self.ruta.parent / "camara.log.2026-11-27").read_text(encoding="utf-8"), "lunes\n")
        self.assertEqual(self.ruta.read_text(encoding="utf-8"), "martes\n")

    def test_se_borran_los_de_mas_de_30_dias(self):
        viejo = self.ruta.parent / "camara.log.2026-10-01"
        reciente = self.ruta.parent / "camara.log.2026-11-10"
        anterior = self.ruta.parent / "camara.log.1"  # formato anterior: no se toca
        for archivo in (viejo, reciente, anterior):
            archivo.write_text("x", encoding="utf-8")
        r = self.registro()
        self.dia += timedelta(days=1)
        r.write("otro día\n")
        r.close()
        self.assertFalse(viejo.exists())
        self.assertTrue(reciente.exists())
        self.assertTrue(anterior.exists())

    def test_el_de_otro_dia_se_archiva_al_arrancar(self):
        self.ruta.write_text("de ayer\n", encoding="utf-8")
        ayer = time.mktime((self.dia - timedelta(days=1)).timetuple()) + 3600
        os.utime(self.ruta, (ayer, ayer))
        r = self.registro()
        r.write("de hoy\n")
        r.close()
        self.assertEqual((self.ruta.parent / "camara.log.2026-11-26").read_text(encoding="utf-8"), "de ayer\n")
        self.assertEqual(self.ruta.read_text(encoding="utf-8"), "de hoy\n")


if __name__ == "__main__":
    unittest.main()
