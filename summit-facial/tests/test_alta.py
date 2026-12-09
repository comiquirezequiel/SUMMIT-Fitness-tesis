import unittest

import numpy as np

from facial.alta import ACEPTADA, RECHAZADA, REINICIO, CapturasAlta, parecidos
from facial.config import Config
from facial.vision import DIMENSION


def vector(a: float, b: float) -> np.ndarray:
    """Vector normalizado en el plano de los dos primeros ejes: la similitud entre dos es el coseno del ángulo."""
    v = np.zeros(DIMENSION, np.float32)
    v[0], v[1] = a, b
    return v / np.linalg.norm(v)


BUENA = vector(1, 0.1)
PARECIDA = vector(1, 0.3)  # similitud con BUENA ≈ 0,98
FLOJA = vector(1, 1.5)  # similitud con BUENA ≈ 0,62; con PARECIDA ≈ 0,76
OTRA = vector(0, 1)  # similitud con BUENA ≈ 0,10


class TestCapturasAlta(unittest.TestCase):
    def test_acepta_capturas_parecidas_hasta_completar(self):
        c = CapturasAlta(3, 0.6)
        self.assertEqual([c.agregar(BUENA), c.agregar(PARECIDA), c.agregar(BUENA)], [ACEPTADA] * 3)
        self.assertTrue(c.completa)
        minima, promedio = c.resumen()
        self.assertGreater(minima, 0.95)

    def test_una_captura_distinta_se_descarta_y_se_vuelve_a_tomar(self):
        c = CapturasAlta(3, 0.6)
        c.agregar(BUENA)
        self.assertEqual(c.agregar(OTRA), RECHAZADA)
        self.assertEqual(len(c.vectores), 1)
        self.assertEqual(c.agregar(PARECIDA), ACEPTADA)
        self.assertEqual(c.rechazos_totales, 1)

    def test_tiene_que_parecerse_a_todas_no_solo_a_una(self):
        c = CapturasAlta(5, 0.7)
        c.agregar(BUENA)
        c.agregar(PARECIDA)
        # FLOJA se parece a PARECIDA (0,76) pero no a BUENA (0,62)
        self.assertEqual(c.agregar(FLOJA), RECHAZADA)

    def test_si_se_rechazan_varias_seguidas_la_mala_era_la_primera_y_se_empieza_de_nuevo(self):
        c = CapturasAlta(3, 0.6, rechazos_max=3)
        c.agregar(OTRA)  # la primera salió mal
        self.assertEqual([c.agregar(BUENA), c.agregar(BUENA)], [RECHAZADA, RECHAZADA])
        self.assertEqual(c.agregar(BUENA), REINICIO)
        self.assertEqual(len(c.vectores), 1)
        np.testing.assert_array_equal(c.vectores[0], BUENA)
        self.assertEqual([c.agregar(PARECIDA), c.agregar(BUENA)], [ACEPTADA, ACEPTADA])
        self.assertTrue(c.completa)
        self.assertEqual(c.reinicios, 1)

    def test_la_foto_es_un_jpg_cuadrado_aunque_la_cara_este_en_un_borde(self):
        import cv2
        from facial.alta import LADO_FOTO, recortar_foto
        cuadro = np.full((480, 640, 3), 120, np.uint8)
        for x in (5, 300, 560):  # izquierda, centro, derecha (la cara se sale del cuadro)
            fila = np.array([x, 150, 150, 150] + [0] * 11, np.float32)
            jpg = recortar_foto(cuadro, fila)
            self.assertEqual(jpg[:2], b"\xff\xd8")
            imagen = cv2.imdecode(np.frombuffer(jpg, np.uint8), cv2.IMREAD_COLOR)
            self.assertEqual(imagen.shape[:2], (LADO_FOTO, LADO_FOTO))

    def test_resumen_con_una_sola_captura(self):
        c = CapturasAlta(1, 0.6)
        c.agregar(BUENA)
        self.assertEqual(c.resumen(), (1.0, 1.0))


class TestParecidos(unittest.TestCase):
    def test_avisa_de_los_parecidos_sin_contar_a_la_misma_persona(self):
        plantillas = {1: np.stack([BUENA]), 2: np.stack([OTRA]), 3: np.stack([OTRA, FLOJA]), 9: np.stack([PARECIDA])}
        encontrados = parecidos(Config(), plantillas, [BUENA, PARECIDA], excluir=9)
        self.assertEqual([i for i, _ in encontrados], [1, 3])  # del más parecido al menos; el 2 no se parece
        self.assertGreater(encontrados[0][1], 0.99)

    def test_sin_nadie_mas_enrolado_no_avisa(self):
        self.assertEqual(parecidos(Config(), {9: np.stack([BUENA])}, [BUENA], excluir=9), [])
        self.assertEqual(parecidos(Config(), {}, [BUENA], excluir=9), [])


if __name__ == "__main__":
    unittest.main()
