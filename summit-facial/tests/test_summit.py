import unittest

import numpy as np

from facial.config import Config
from facial.decision import RECONOCIDO, SIN_RESPUESTA, Respuesta
from facial.summit import ErrorSummit, GaleriaSummit, PuenteSummit, base64_a_vector, vector_a_base64
from facial.vision import DIMENSION

E = np.eye(DIMENSION, dtype=np.float32)


class ClienteFalso:
    """Hace de backend: guarda los pedidos y responde lo mínimo."""

    def __init__(self):
        self.pedidos = []
        self.version_actual = "2-10"
        self.falla = False
        self.fallas_de_ingreso = 0  # cuántos avisos de ingreso fallan antes de andar
        self.estado_de_la_falla = None

    def _anotar(self, *pedido):
        if self.falla:
            raise ErrorSummit("sin conexión")
        self.pedidos.append(pedido)

    def plantillas(self):
        self._anotar("plantillas")
        return {"version": self.version_actual, "recientesMax": 2, "socios": [
            {"idUsuario": 7, "nombre": "Ana Pérez", "plantillas": [
                {"tipo": "ALTA", "vector": vector_a_base64(E[0])},
                {"tipo": "RECIENTE", "vector": vector_a_base64(E[1])}]}]}

    def version(self):
        self._anotar("version")
        return self.version_actual

    def ingreso(self, id_usuario, puntaje, vector):
        if self.fallas_de_ingreso:
            self.fallas_de_ingreso -= 1
            raise ErrorSummit("no", self.estado_de_la_falla)
        self._anotar("ingreso", id_usuario, puntaje, vector is not None)
        return {"ficha": {"nombreSocio": "Ana Pérez", "permitido": True}, "guardadaEnGaleria": vector is not None,
                "versionAntes": self.version_actual, "version": "3-11"}

    def estado(self, fase, mensaje):
        self._anotar("estado", fase, mensaje)

    def pedido(self):
        self._anotar("pedido")
        return None


def respuesta(tipo=RECONOCIDO, **cambios):
    r = Respuesta(tipo, 7 if tipo == RECONOCIDO else None, 0.8, 0.2, 1.0, 6, 0.5, True)
    r.vector = E[2]
    for k, v in cambios.items():
        setattr(r, k, v)
    return r


class TestCodificacion(unittest.TestCase):
    def test_ida_y_vuelta_en_base64_float32(self):
        v = np.random.default_rng(3).standard_normal(DIMENSION).astype(np.float32)
        np.testing.assert_array_equal(base64_a_vector(vector_a_base64(v)), v)
        self.assertEqual(len(vector_a_base64(v)), 2048)  # 1.536 bytes en base64


class TestGaleriaSummit(unittest.TestCase):
    def test_carga_y_rota_las_recientes_con_el_maximo_de_summit(self):
        g = GaleriaSummit(ClienteFalso())
        g.cargar()
        self.assertEqual(g.socios(), {7: "Ana Pérez"})
        self.assertEqual(g.cantidad_plantillas(7), (1, 1))
        np.testing.assert_array_equal(g.anclas(7), [E[0]])
        for i in (2, 3):
            g.agregar_reciente(7, E[i], 0.8, maximo=99)  # el máximo es el de SUMMIT (2), no el local
        self.assertEqual(g.cantidad_plantillas(7), (1, 2))
        np.testing.assert_array_equal(g.plantillas()[7], [E[0], E[2], E[3]])


    def test_los_vectores_del_reconocedor_anterior_no_se_usan(self):
        class ConViejos(ClienteFalso):
            def plantillas(self):
                datos = super().plantillas()
                viejo = np.zeros(128, np.float32)
                viejo[0] = 1
                datos["socios"].append({"idUsuario": 8, "nombre": "Beto Gómez", "plantillas": [
                    {"tipo": "ALTA", "vector": vector_a_base64(viejo)}]})
                return datos

        g = GaleriaSummit(ConViejos())
        g.cargar()
        self.assertEqual(g.socios(), {7: "Ana Pérez"})  # Beto no entra por la cara hasta rehacer el alta
        self.assertEqual(g.desactualizados, [8])
        self.assertIn("1 con un alta del reconocedor anterior", g.resumen())
        self.assertIn("socios 8", g.resumen())
        self.assertNotIn("Beto", g.resumen())  # el registro lleva ids, no nombres


class TestPuente(unittest.TestCase):
    def setUp(self):
        self.cliente = ClienteFalso()
        self.galeria = GaleriaSummit(self.cliente)
        self.galeria.cargar()
        self.cliente.pedidos.clear()
        self.puente = PuenteSummit(self.cliente, self.galeria, Config(), log=lambda *_: None)

    def test_avisa_el_ingreso_y_manda_el_vector_solo_si_va_a_la_galeria(self):
        self.galeria.agregar_reciente(7, E[2], 0.8, 5)  # como el motor, antes de avisar
        self.puente.responder(respuesta(a_galeria=True))
        self.assertEqual(self.galeria.version, "3-11")  # la copia en memoria quedó igual que la base
        self.cliente.version_actual = "3-11"
        self.puente.responder(respuesta(a_galeria=False))
        self.assertEqual(self.cliente.pedidos, [("ingreso", 7, 0.8, True), ("ingreso", 7, 0.8, False)])
        self.assertEqual(self.galeria.version, "3-11")

    def test_si_algo_cambio_antes_del_ingreso_se_recarga(self):
        # Recepción anuló un ingreso (o borró los datos de alguien) y la cámara todavía no preguntó la versión
        self.cliente.version_actual = "1-10"
        self.puente.responder(respuesta(a_galeria=False))
        self.assertIsNone(self.galeria.version)
        self.assertTrue(self.puente.tic("ESCANEANDO", "", 100.0))  # se recarga enseguida
        self.assertIn(("plantillas",), self.cliente.pedidos)

    def test_si_la_lectura_guardada_no_esta_en_memoria_se_recarga(self):
        self.puente.responder(respuesta(a_galeria=True))  # se recargó entre medio: la memoria no tiene esa lectura
        self.assertIsNone(self.galeria.version)

    def test_un_backend_sin_la_version_de_antes_hace_recargar(self):
        self.cliente.ingreso = lambda *a: {"ficha": {"permitido": True}, "guardadaEnGaleria": False, "version": "9-9"}
        self.puente.responder(respuesta(a_galeria=False))
        self.assertIsNone(self.galeria.version)

    def test_si_el_aviso_falla_por_algo_pasajero_se_reintenta(self):
        for estado in (None, 429, 500, 503):
            with self.subTest(estado=estado):
                self.setUp()
                momento = [50.0]
                self.puente._reloj = lambda: momento[0]
                self.cliente.fallas_de_ingreso, self.cliente.estado_de_la_falla = 2, estado
                self.puente.responder(respuesta(a_galeria=False))
                self.assertEqual(self.cliente.pedidos, [])
                self.assertEqual(self.puente.reintentar(50.5), [])  # todavía no toca
                self.assertEqual(self.puente.reintentar(51.0), [])  # falla otra vez
                self.assertEqual(self.puente.reintentar(52.0), [])  # anda: aunque la persona ya se haya ido
                self.assertEqual(self.cliente.pedidos, [("ingreso", 7, 0.8, False)])
                self.assertEqual(self.puente.reintentar(60.0), [])  # y no se repite
                self.assertEqual(len(self.cliente.pedidos), 1)

    def test_si_no_se_logra_a_tiempo_se_libera_al_socio(self):
        self.puente._reloj = lambda: 0.0
        self.cliente.fallas_de_ingreso = 99
        self.puente.responder(respuesta(a_galeria=False))
        espera = Config().reintentar_ingreso_s
        self.assertEqual(self.puente.reintentar(espera / 2), [])
        self.assertEqual(self.puente.reintentar(espera + 1), [7])  # el motor lo puede registrar de nuevo
        self.assertEqual(self.puente.reintentar(espera + 5), [])

    def test_un_rechazo_no_se_reintenta(self):
        # Por ejemplo, se le borraron los datos faciales: insistir no cambia nada, se recarga la galería
        self.puente._reloj = lambda: 0.0
        self.cliente.fallas_de_ingreso, self.cliente.estado_de_la_falla = 1, 400
        self.puente.responder(respuesta(a_galeria=False))
        self.assertIsNone(self.galeria.version)
        self.assertEqual(self.puente.reintentar(100.0), [])
        self.assertEqual(self.cliente.pedidos, [])

    def test_una_respuesta_que_no_se_entiende_no_rompe_nada(self):
        for raro in (None, {}, [], {"ficha": None}):
            self.cliente.ingreso = lambda *a, raro=raro: raro
            self.puente.responder(respuesta(a_galeria=False))
            self.assertIsNone(self.galeria.version)

    def test_la_misma_persona_parada_enfrente_no_es_un_ingreso_nuevo(self):
        self.puente.responder(respuesta(repetida=True))
        self.assertEqual(self.cliente.pedidos, [])

    def test_a_recepcion_no_se_le_avisa_que_alguien_no_es_socio(self):
        self.puente.responder(respuesta(SIN_RESPUESTA))
        self.assertEqual(self.cliente.pedidos, [])

    def test_si_falla_el_aviso_se_recarga_la_galeria_despues(self):
        self.cliente.falla = True
        self.puente.responder(respuesta(a_galeria=True))
        self.assertIsNone(self.galeria.version)
        self.cliente.falla = False
        self.assertTrue(self.puente.tic("SIN_ROSTRO", "Acercate", 100.0))
        self.assertIn(("plantillas",), self.cliente.pedidos)

    def test_el_estado_se_manda_al_cambiar_y_cada_tanto(self):
        self.puente.tic("SIN_ROSTRO", "Acercate", 0.0)
        self.puente.tic("SIN_ROSTRO", "Acercate", 1.0)
        self.puente.tic("ESCANEANDO", "Escaneando...", 1.2)
        self.puente.tic("ESCANEANDO", "Escaneando...", 7.0)
        estados = [p for p in self.cliente.pedidos if p[0] == "estado"]
        self.assertEqual([e[1] for e in estados], ["SIN_ROSTRO", "ESCANEANDO", "ESCANEANDO"])

    def test_mientras_se_escanea_el_estado_no_se_manda_en_cada_cambio(self):
        # La persona se mueve: el estado cambia 5 veces por segundo durante 4 segundos
        for i in range(20):
            self.puente.tic("ESCANEANDO" if i % 2 else "AJUSTANDO", "", 10.0 + i * 0.2)
        estados = [p for p in self.cliente.pedidos if p[0] == "estado"]
        self.assertLessEqual(len(estados), 9)
        self.puente.tic("APAGADA", "", 13.9)  # las demás fases se avisan en el momento
        self.assertEqual(self.cliente.pedidos[-1][:2], ("estado", "APAGADA"))

    def test_recarga_cuando_cambia_la_version_en_summit(self):
        self.assertFalse(self.puente.tic("SIN_ROSTRO", "", 0.0))
        self.cliente.version_actual = "3-12"  # un alta nueva en SUMMIT
        self.assertFalse(self.puente.tic("SIN_ROSTRO", "", 1.0))  # todavía no toca preguntar
        self.assertTrue(self.puente.tic("SIN_ROSTRO", "", 6.0))
        self.assertEqual(self.galeria.version, "3-12")

    def test_si_summit_no_responde_un_rato_hay_que_soltar_la_camara(self):
        espera = Config().soltar_sin_summit_s
        self.assertFalse(self.puente.sin_summit(0.0))
        self.cliente.falla = True  # se cerró el backend
        self.puente.pedido_pendiente(10.0)
        self.assertFalse(self.puente.sin_summit(10.0 + espera / 2))  # un corte corto (un reinicio) no la suelta todavía
        self.assertTrue(self.puente.sin_summit(10.0 + espera))
        self.cliente.falla = False  # volvió
        self.puente.pedido_pendiente(10.0 + espera + 3)
        self.assertFalse(self.puente.sin_summit(10.0 + espera + 3))

    def test_el_corte_cuenta_desde_la_primera_falla(self):
        espera = Config().soltar_sin_summit_s
        self.cliente.falla = True
        self.puente.tic("SIN_ROSTRO", "", 0.0)
        self.puente.pedido_pendiente(espera - 1)  # sigue caído: no vuelve a empezar a contar
        self.assertTrue(self.puente.sin_summit(espera))

    def test_sin_conexion_no_reintenta_en_cada_vuelta(self):
        self.cliente.falla = True
        self.puente.tic("SIN_ROSTRO", "", 0.0)
        self.cliente.falla = False
        self.puente.tic("SIN_ROSTRO", "", 1.0)
        self.assertEqual(self.cliente.pedidos, [])
        self.puente.tic("SIN_ROSTRO", "", 2.5)
        self.assertTrue(self.cliente.pedidos)


class TestBotonDeLaCamara(unittest.TestCase):
    """Recepción prende o apaga la cámara desde el panel: SUMMIT lo dice en el encabezado X-Summit-Camara."""

    def setUp(self):
        import http.server
        import threading

        prueba = self

        class Backend(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(204)
                if prueba.camara is not None:
                    self.send_header("X-Summit-Camara", prueba.camara)
                if prueba.olvidar:
                    self.send_header("X-Summit-Olvidar", prueba.olvidar)
                self.end_headers()

            def log_message(self, *args):
                pass

        self.camara = "APAGADA"
        self.olvidar = None
        self.servidor = http.server.HTTPServer(("127.0.0.1", 0), Backend)
        threading.Thread(target=self.servidor.serve_forever, daemon=True).start()
        from facial.summit import ClienteSummit
        self.cliente = ClienteSummit(f"http://127.0.0.1:{self.servidor.server_port}", "token")
        self.puente = PuenteSummit(self.cliente, GaleriaSummit(self.cliente), Config(), log=lambda *_: None)

    def tearDown(self):
        self.servidor.shutdown()
        self.servidor.server_close()

    def test_se_entera_con_la_consulta_de_pedidos(self):
        self.assertTrue(self.puente.encendida)  # hasta saber otra cosa, prendida
        self.assertIsNone(self.puente.pedido_pendiente(0.0))
        self.assertFalse(self.puente.encendida)
        self.camara = "ENCENDIDA"
        self.puente.pedido_pendiente(5.0)
        self.assertTrue(self.puente.encendida)

    def test_sin_encabezado_queda_como_estaba(self):
        self.puente.pedido_pendiente(0.0)
        self.camara = None  # un backend viejo, sin el botón
        self.puente.pedido_pendiente(5.0)
        self.assertFalse(self.puente.encendida)

    def test_prestada_para_una_foto_la_suelta_y_sabe_por_que(self):
        self.camara = "PRESTADA"
        self.puente.pedido_pendiente(0.0)
        self.assertFalse(self.puente.encendida)
        self.assertTrue(self.puente.prestada)
        self.camara = "ENCENDIDA"
        self.puente.pedido_pendiente(5.0)
        self.assertTrue(self.puente.encendida)
        self.assertFalse(self.puente.prestada)

    def test_se_entera_de_los_ingresos_anulados_una_sola_vez(self):
        self.olvidar = "12,7"
        self.puente.pedido_pendiente(0.0)
        self.assertEqual(self.puente.olvidados(), [12, 7])
        self.assertEqual(self.puente.olvidados(), [])
        self.olvidar = None
        self.puente.pedido_pendiente(5.0)
        self.assertEqual(self.puente.olvidados(), [])

    def test_un_cliente_sin_el_dato_no_olvida_a_nadie(self):
        self.assertEqual(PuenteSummit(ClienteFalso(), GaleriaSummit(ClienteFalso()), Config()).olvidados(), [])

    def test_un_cliente_sin_el_dato_se_toma_como_prendida(self):
        self.assertTrue(PuenteSummit(ClienteFalso(), GaleriaSummit(ClienteFalso()), Config()).encendida)


if __name__ == "__main__":
    unittest.main()
