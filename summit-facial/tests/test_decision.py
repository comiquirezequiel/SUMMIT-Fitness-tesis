import unittest

import numpy as np

from facial.config import Config
from facial.decision import RECONOCIDO, SIN_RESPUESTA, ControlIngreso, Escaneo

IDS = np.array([1, 2])


def escanear(escaneo, puntajes_por_cuadro, inicio=0.0, paso=0.1):
    """Pasa los cuadros de a `paso` segundos y devuelve (respuesta, momento) de la primera respuesta."""
    for i, puntajes in enumerate(puntajes_por_cuadro):
        ahora = inicio + i * paso
        r = escaneo.agregar(IDS, np.array(puntajes, dtype=np.float64), ahora)
        if r is not None:
            return r, ahora
    return None, None


class TestEscaneo(unittest.TestCase):
    def setUp(self):
        self.cfg = Config()
        self.escaneo = Escaneo(self.cfg)

    def test_puntaje_alto_responde_con_el_primer_cuadro(self):
        r, cuando = escanear(self.escaneo, [[0.80, 0.20]] * 10)
        self.assertEqual(r.tipo, RECONOCIDO)
        self.assertEqual(r.id_socio, 1)
        self.assertTrue(r.inmediata)
        self.assertEqual(cuando, 0.0)  # sin tiempo mínimo
        self.assertEqual(r.cuadros, 1)
        self.assertAlmostEqual(r.mejor_cuadro, 0.80)

    def test_puntaje_alto_sin_margen_no_alcanza(self):
        # Dos socios casi iguales: ni el cuadro suelto ni el promedio le sacan margen_min al segundo
        r, _ = escanear(self.escaneo, [[0.80, 0.75]] * 40)
        self.assertIsNone(r)

    def test_puntaje_medio_responde_en_cuanto_hay_cuadros_min(self):
        r, cuando = escanear(self.escaneo, [[0.55, 0.20]] * 10)
        self.assertEqual(r.id_socio, 1)
        self.assertFalse(r.inmediata)
        self.assertEqual(r.cuadros, self.cfg.cuadros_min)
        self.assertAlmostEqual(cuando, (self.cfg.cuadros_min - 1) * 0.1)

    def test_desconocido_nunca_responde_y_al_irse_queda_en_el_registro(self):
        r, _ = escanear(self.escaneo, [[0.30, 0.20]] * 100)  # 10 segundos enfrente: no hay tiempo máximo
        self.assertIsNone(r)
        self.assertTrue(self.escaneo.activo)
        self.assertIsNone(self.escaneo.tomar_salida())  # mientras sigue enfrente no se registra nada
        self.escaneo.sin_rostro(9.9 + self.cfg.rostro_perdido_s + 0.01)
        salida = self.escaneo.tomar_salida()
        self.assertEqual(salida.tipo, SIN_RESPUESTA)
        self.assertIsNone(salida.id_socio)
        self.assertAlmostEqual(salida.puntaje, 0.30)
        self.assertAlmostEqual(salida.mejor_cuadro, 0.30)
        self.assertEqual(salida.cuadros, 100)
        self.assertIsNone(self.escaneo.tomar_salida())

    def test_el_promedio_es_el_de_la_ventana_movil(self):
        # 2 s de una pose mala y después buena: responde al rato de mejorar, sin arrastrar los cuadros viejos
        cuadros = [[0.30, 0.20]] * 20 + [[0.55, 0.20]] * 30
        r, cuando = escanear(self.escaneo, cuadros)
        self.assertEqual(r.id_socio, 1)
        self.assertLess(cuando, 2.0 + self.cfg.ventana_s)

    def test_sin_mayoria_no_responde(self):
        # El 1 gana por mucho en un tercio de los cuadros y el 2 por poco en el resto: buen promedio, sin mayoría
        r, _ = escanear(self.escaneo, [[0.68, 0.30], [0.45, 0.47], [0.45, 0.47]] * 15)
        self.assertIsNone(r)

    def test_el_mejor_cuadro_es_el_pico_de_todo_el_escaneo(self):
        # Un cuadro suelto de 0,66 (no llega a puntaje alto) y después el promedio: el registro guarda el pico
        cuadros = [[0.25, 0.15], [0.66, 0.15], [0.25, 0.15]] * 5  # promedio de la ventana ≈ 0,39
        for i, p in enumerate(cuadros):
            self.assertIsNone(self.escaneo.agregar(IDS, np.array(p), i * 0.1))
        self.escaneo.sin_rostro(1.4 + self.cfg.rostro_perdido_s + 0.01)
        salida = self.escaneo.tomar_salida()
        self.assertAlmostEqual(salida.mejor_cuadro, 0.66)
        self.assertLess(salida.puntaje, 0.66)  # el mejor promedio es más bajo

    def test_si_el_rostro_se_pierde_se_descarta_lo_juntado(self):
        for i in range(4):
            self.assertIsNone(self.escaneo.agregar(IDS, np.array([0.40, 0.1]), i * 0.1))
        self.escaneo.sin_rostro(0.3 + self.cfg.rostro_perdido_s + 0.01)
        self.assertFalse(self.escaneo.activo)
        self.assertAlmostEqual(self.escaneo.tomar_salida().puntaje, 0.40)

    def test_un_vistazo_de_pocos_cuadros_no_queda_en_el_registro(self):
        # Alguien que pasa por delante: 3 cuadros (menos que cuadros_min) con buen puntaje, y se va
        for i in range(self.cfg.cuadros_min - 1):
            self.assertIsNone(self.escaneo.agregar(IDS, np.array([0.60, 0.1]), i * 0.1))
        self.escaneo.sin_rostro(0.2 + self.cfg.rostro_perdido_s + 0.01)
        self.assertFalse(self.escaneo.activo)
        self.assertIsNone(self.escaneo.tomar_salida())

    def test_cuadros_separados_no_se_suman(self):
        self.assertIsNone(self.escaneo.agregar(IDS, np.array([0.5, 0.1]), 0.0))
        # El siguiente llega tarde: arranca un escaneo nuevo en vez de sumar al anterior (el de un cuadro no se anota)
        self.assertIsNone(self.escaneo.agregar(IDS, np.array([0.5, 0.1]), 2.0))
        self.assertTrue(self.escaneo.activo)
        self.assertIsNone(self.escaneo.tomar_salida())

    def test_galeria_vacia_nunca_responde(self):
        vacio = np.array([], dtype=np.int64)
        for i in range(40):
            self.assertIsNone(self.escaneo.agregar(vacio, np.array([]), i * 0.1))

    def test_un_solo_socio_no_necesita_margen(self):
        uno = np.array([7])
        r = None
        for i in range(10):
            r = r or self.escaneo.agregar(uno, np.array([0.6]), i * 0.1)
        self.assertEqual(r.id_socio, 7)
        self.assertFalse(r.inmediata)
        self.assertTrue(Escaneo(self.cfg).agregar(uno, np.array([0.75]), 0.0).inmediata)


class TestControlIngreso(unittest.TestCase):
    def setUp(self):
        self.cfg = Config()
        self.control = ControlIngreso(self.cfg)

    def reconocer(self, inicio):
        for i in range(10):
            r = self.control.cuadro(IDS, np.array([0.8, 0.2]), inicio + i * 0.1)
            if r:
                return r
        self.fail("no respondió")

    def test_pausa_por_socio_y_nuevo_ingreso_despues(self):
        primera = self.reconocer(0.0)
        self.assertFalse(primera.repetida)
        self.assertTrue(self.reconocer(10.0).repetida)  # sigue enfrente: no es un ingreso nuevo
        self.assertFalse(self.reconocer(10.0 + self.cfg.pausa_socio_s + 1).repetida)  # volvió más tarde

    def test_anulado_se_registra_de_nuevo_cuando_sale_de_cuadro_y_vuelve(self):
        primera = self.reconocer(0.0)
        self.assertFalse(primera.repetida)
        self.control.olvidar(1, 5.0)  # recepción anuló el ingreso
        # Sigue enfrente (la cámara se pudo equivocar): no se lo vuelve a tomar por el mismo socio
        self.control.presencia(True, 9.0)
        self.assertTrue(self.reconocer(10.0).repetida)
        # Sale de cuadro un momento y vuelve: es un ingreso nuevo, aunque no pasó la pausa por socio
        self.control.presencia(False, 20.0)
        self.control.presencia(False, 20.0 + self.cfg.salir_de_cuadro_s)
        self.control.presencia(True, 22.0)
        self.assertFalse(self.reconocer(25.0).repetida)
        self.assertTrue(self.reconocer(30.0).repetida)  # y desde ahí vuelve a correr la pausa

    def test_un_parpadeo_sin_rostro_no_cuenta_como_salir(self):
        self.reconocer(0.0)
        self.control.olvidar(1, 5.0)
        self.control.presencia(False, 6.0)
        self.control.presencia(True, 6.0 + self.cfg.salir_de_cuadro_s / 2)
        self.control.presencia(False, 7.5)
        self.assertTrue(self.reconocer(8.0).repetida)

    def test_olvidar_a_otro_socio_o_un_ingreso_viejo_no_cambia_nada(self):
        self.reconocer(0.0)
        self.control.olvidar(2, 5.0)  # no lo registró la cámara
        self.assertTrue(self.reconocer(10.0).repetida)
        self.control.olvidar(1, self.cfg.pausa_socio_s + 5)  # ya había pasado la pausa: no espera que salga
        self.assertFalse(self.reconocer(self.cfg.pausa_socio_s + 6).repetida)

    def test_liberado_se_registra_de_nuevo_aunque_siga_enfrente(self):
        self.reconocer(0.0)
        self.control.liberar(1)  # SUMMIT no recibió su ingreso
        self.control.presencia(True, 3.0)
        self.assertFalse(self.reconocer(5.0).repetida)

    def test_descanso_despues_de_responder(self):
        r = self.reconocer(0.0)
        momento = r.duracion_s
        self.assertFalse(self.control.escuchando(momento + 0.1))
        self.assertIsNone(self.control.cuadro(IDS, np.array([0.8, 0.2]), momento + 0.1))
        self.assertTrue(self.control.escuchando(momento + self.cfg.espera_tras_respuesta_s))


if __name__ == "__main__":
    unittest.main()
