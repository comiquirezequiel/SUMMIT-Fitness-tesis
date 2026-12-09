import tempfile
import unittest
from pathlib import Path

import numpy as np

from facial.config import Config
from facial.decision import RECONOCIDO, SIN_RESPUESTA, Escaneo, Respuesta
from facial.galeria import Galeria, admite_reciente
from facial.vision import DIMENSION

E = np.eye(DIMENSION, dtype=np.float32)


def unitario(*pesos):
    v = sum(p * E[i] for i, p in enumerate(pesos))
    return (v / np.linalg.norm(v)).astype(np.float32)


def lectura(vector, puntaje=0.7, **cambios):
    r = Respuesta(RECONOCIDO, 1, puntaje, 0.2, 1.0, 6, 0.5, True)
    r.vector = vector
    for k, v in cambios.items():
        setattr(r, k, v)
    return r


class TestRecientes(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.ruta = Path(self.dir.name) / "g.json"
        self.g = Galeria(self.ruta)
        self.g.enrolar(1, "Ana", [E[0], E[1]])

    def tearDown(self):
        self.dir.cleanup()

    def test_cada_lectura_nueva_reemplaza_a_la_mas_vieja_y_el_alta_no_se_toca(self):
        for i in range(2, 6):  # 4 lecturas con lugar para 2
            self.g.agregar_reciente(1, E[i], 0.7, maximo=2)
        self.g.guardar()
        g = Galeria(self.ruta)
        self.assertEqual(g.cantidad_plantillas(1), (2, 2))
        np.testing.assert_allclose(g.anclas(1), [E[0], E[1]])
        np.testing.assert_allclose(g.plantillas()[1], [E[0], E[1], E[4], E[5]])  # quedaron las 2 últimas

    def test_volver_a_enrolar_borra_las_recientes(self):
        self.g.agregar_reciente(1, E[2], 0.7, maximo=5)
        self.g.enrolar(1, "Ana", [E[3]])
        self.assertEqual(self.g.cantidad_plantillas(1), (1, 0))

    def test_admite_solo_lecturas_sin_dudas_y_parecidas_al_alta(self):
        cfg, anclas = Config(), self.g.anclas(1)
        parecida = unitario(1, 0.3)  # similitud con E[0] ≈ 0.96
        self.assertTrue(admite_reciente(lectura(parecida), anclas, cfg))
        self.assertFalse(admite_reciente(lectura(parecida, repetida=True), anclas, cfg))  # sigue parado enfrente
        self.assertFalse(admite_reciente(lectura(parecida, puntaje=0.50), anclas, cfg))  # pasa acceso, no galería
        self.assertFalse(admite_reciente(lectura(parecida, tipo=SIN_RESPUESTA), anclas, cfg))
        # Alto puntaje (por parecerse a lecturas recientes) pero lejos de las fotos de alta: no entra
        self.assertFalse(admite_reciente(lectura(unitario(0.3, 0, 1)), anclas, cfg))

    def test_con_recientes_max_cero_no_guarda(self):
        cfg = Config()
        cfg.recientes_max = 0
        self.assertFalse(admite_reciente(lectura(E[0]), self.g.anclas(1), cfg))


class TestVectoresDelReconocedorAnterior(unittest.TestCase):
    def test_los_de_128_valores_no_se_usan_para_reconocer(self):
        with tempfile.TemporaryDirectory() as d:
            g = Galeria(Path(d) / "g.json")
            viejo = np.zeros(128, np.float32)
            viejo[0] = 1
            g.enrolar(1, "Ana", [viejo, viejo])
            g.enrolar(2, "Beto", [E[0]])
            self.assertEqual(g.plantillas()[1].shape, (0, DIMENSION))  # Ana necesita --reemplazar
            self.assertEqual(g.anclas(1).shape, (0, DIMENSION))
            np.testing.assert_array_equal(g.plantillas()[2], [E[0]])


class TestVectorDelEscaneo(unittest.TestCase):
    def test_la_respuesta_trae_el_promedio_normalizado_de_los_cuadros(self):
        # Puntaje medio: responde con el promedio de los cuadros de la ventana (con uno alto, sería un solo cuadro)
        escaneo, ids, r = Escaneo(Config()), np.array([1, 2]), None
        for i in range(10):
            vector = E[0] if i % 2 == 0 else E[1]
            r = r or escaneo.agregar(ids, np.array([0.55, 0.2]), i * 0.1, vector)
        np.testing.assert_allclose(r.vector[:2], [np.sqrt(0.5), np.sqrt(0.5)], atol=1e-6)
        self.assertAlmostEqual(float(np.linalg.norm(r.vector)), 1.0, places=6)


if __name__ == "__main__":
    unittest.main()
