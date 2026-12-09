import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

from facial import vision
from facial.config import Config, cargar, ruta_de
from facial.galeria import Galeria


def fila(ojo_a=(100, 100), ojo_b=(160, 100), nariz=(130, 130), boca_a=(108, 160), boca_b=(152, 160), ancho=150):
    """Fila de YuNet armada a mano: caja, 5 puntos y confianza."""
    return np.array([60, 40, ancho, ancho, *ojo_a, *ojo_b, *nariz, *boca_a, *boca_b, 0.95], dtype=np.float32)


class TestPose(unittest.TestCase):
    def test_de_frente(self):
        f = fila()
        self.assertAlmostEqual(vision.giro(f), 0.0)
        self.assertAlmostEqual(vision.inclinacion(f), 0.0)
        self.assertTrue(vision.evaluar_pose(f, Config()).valido)

    def test_giro_a_un_costado_y_al_otro(self):
        self.assertAlmostEqual(vision.giro(fila(nariz=(148, 130))), 0.3)
        self.assertAlmostEqual(vision.giro(fila(nariz=(112, 130))), -0.3)
        self.assertFalse(vision.evaluar_pose(fila(nariz=(148, 130)), Config()).valido)

    def test_inclinacion_no_depende_del_orden_de_los_ojos(self):
        f = fila(ojo_a=(100, 100), ojo_b=(160, 116))
        g = fila(ojo_a=(160, 116), ojo_b=(100, 100))
        self.assertAlmostEqual(vision.inclinacion(f), vision.inclinacion(g))
        self.assertGreater(abs(vision.inclinacion(f)), 14)

    def test_rostro_chico_pide_acercarse(self):
        e = vision.evaluar_pose(fila(ancho=80), Config())
        self.assertFalse(e.valido)
        self.assertIn("Acercate", e.motivo)

    def test_quietud_pide_cuadros_seguidos_sin_moverse(self):
        q = vision.Quietud(Config())
        self.assertFalse(q.agregar(fila()))
        self.assertFalse(q.agregar(fila()))
        self.assertTrue(q.agregar(fila()))
        movida = fila()
        movida[0] += 40
        self.assertFalse(q.agregar(movida))


class TestBuscador(unittest.TestCase):
    def test_puntaje_por_socio_es_su_plantilla_mas_parecida(self):
        e = np.eye(vision.DIMENSION, dtype=np.float32)
        b = vision.Buscador({5: np.stack([e[0], e[1]]), 2: e[2:3], 9: np.zeros((0, vision.DIMENSION), np.float32)})
        self.assertEqual(list(b.ids), [2, 5])  # el socio sin plantillas no entra
        np.testing.assert_allclose(b.puntajes(e[1]), [0.0, 1.0])
        np.testing.assert_allclose(b.puntajes(e[2]), [1.0, 0.0])

    def test_galeria_vacia(self):
        self.assertEqual(len(vision.Buscador({}).puntajes(np.ones(vision.DIMENSION, np.float32))), 0)


class TestGaleriaYConfig(unittest.TestCase):
    def test_enrolar_guardar_leer_y_borrar(self):
        with tempfile.TemporaryDirectory() as d:
            ruta = Path(d) / "g.json"
            g = Galeria(ruta)
            v = np.random.default_rng(1).standard_normal((3, vision.DIMENSION)).astype(np.float32)
            g.enrolar(4, "Ana Pérez", list(v))
            g.guardar()
            leida = Galeria(ruta)
            self.assertEqual(leida.socios(), {4: "Ana Pérez"})
            np.testing.assert_allclose(leida.plantillas()[4], v, atol=1e-5)
            self.assertNotIn("imagen", ruta.read_text(encoding="utf-8"))
            self.assertTrue(leida.borrar(4))
            leida.guardar()
            self.assertEqual(Galeria(ruta).socios(), {})

    def test_config_local_reemplaza_y_rechaza_claves_desconocidas(self):
        with tempfile.TemporaryDirectory() as d:
            ruta = Path(d) / "config.local.json"
            ruta.write_text(json.dumps({"umbral_acceso": 0.5, "indice_camara": 1}), encoding="utf-8")
            cfg = cargar(ruta)
            self.assertEqual((cfg.umbral_acceso, cfg.indice_camara), (0.5, 1))
            ruta.write_text(json.dumps({"umbral": 0.5}), encoding="utf-8")
            with self.assertRaises(ValueError):
                cargar(ruta)



class SFaceFalso:
    """Devuelve un "vector" que depende de qué lado de la imagen es más claro, para notar el espejado."""

    def feature(self, img):
        izquierda, derecha = float(img[:, :56].mean()), float(img[:, 56:].mean())
        return np.array([[izquierda, derecha, 1.0]], np.float32)


def intel_falso(entrada):
    """Como el modelo de Intel (canales x alto x ancho): lo mismo que SFaceFalso pero con otro tercer valor."""
    img = entrada[0]
    izquierda, derecha = float(img[:, :, :64].mean()), float(img[:, :, 64:].mean())
    return [np.array([[izquierda, derecha, 2.0]], np.float32)]


def unidad(v):
    v = np.asarray(v, np.float64)
    return v / np.linalg.norm(v)


class TestVectorJunto(unittest.TestCase):
    def reconocedor(self, espejo):
        r = vision.Reconocedor.__new__(vision.Reconocedor)
        r._sface, r._intel, r._espejo = SFaceFalso(), intel_falso, espejo
        return r

    def caras(self):
        cara = np.zeros((112, 112, 3), np.uint8)
        cara[:, :56] = 200  # mitad izquierda clara
        cara_intel = np.zeros((128, 128, 3), np.uint8)
        cara_intel[:, :64] = 200
        return cara, cara_intel

    def test_junta_sface_e_intel_cada_uno_normalizado(self):
        r = self.reconocedor(False)
        cara, cara_intel = self.caras()
        r.alinear_intel = lambda cuadro, fila: cara_intel
        v = r.vector(None, None, cara)
        esperado = np.concatenate([unidad([200, 0, 1.0]), unidad([200, 0, 2.0])]) / np.sqrt(2)
        np.testing.assert_allclose(v, esperado, rtol=1e-5)
        self.assertAlmostEqual(float(np.linalg.norm(v)), 1.0, places=5)

    def test_la_similitud_es_el_promedio_de_las_dos(self):
        a = np.concatenate([unidad([1, 0, 0]), unidad([1, 0])]) / np.sqrt(2)
        b = np.concatenate([unidad([1, 1, 0]), unidad([0, 1])]) / np.sqrt(2)
        self.assertAlmostEqual(float(a @ b), (unidad([1, 0, 0]) @ unidad([1, 1, 0]) + 0.0) / 2, places=6)

    def test_con_espejo_cada_uno_suma_la_cara_espejada(self):
        r = self.reconocedor(True)
        cara, cara_intel = self.caras()
        r.alinear_intel = lambda cuadro, fila: cara_intel
        v = r.vector(None, None, cara)
        sface = unidad(unidad([200, 0, 1.0]) + unidad([0, 200, 1.0]))
        intel = unidad(unidad([200, 0, 2.0]) + unidad([0, 200, 2.0]))
        np.testing.assert_allclose(v, np.concatenate([sface, intel]) / np.sqrt(2), rtol=1e-5)

    def test_vigente_solo_el_tamano_actual(self):
        self.assertTrue(vision.vigente(np.zeros(vision.DIMENSION)))
        self.assertFalse(vision.vigente(np.zeros(128)))


MODELOS = [ruta_de(Config().modelo_reconocimiento), ruta_de(Config().modelo_reconocimiento_intel)]


@unittest.skipUnless(all(m.exists() for m in MODELOS), "faltan los modelos (descargar_modelos.py)")
class TestModelosDeVerdad(unittest.TestCase):
    def test_una_cara_inventada_da_un_vector_normalizado_de_384(self):
        from benchmark import cara_inventada
        r = vision.Reconocedor.desde_config(Config())
        cuadro = np.random.default_rng(0).integers(0, 256, (480, 640, 3), dtype=np.uint8)
        fila = cara_inventada(cuadro)
        v = r.vector(cuadro, fila)
        self.assertEqual(v.shape, (vision.DIMENSION,))
        self.assertAlmostEqual(float(np.linalg.norm(v)), 1.0, places=5)
        # Cada mitad pesa lo mismo: largo 1/raíz de 2
        self.assertAlmostEqual(float(np.linalg.norm(v[:vision.DIMENSION_SFACE])), 1 / np.sqrt(2), places=5)
        np.testing.assert_allclose(r.vector(cuadro, fila, r.alinear(cuadro, fila)), v, atol=1e-6)


if __name__ == "__main__":
    unittest.main()
