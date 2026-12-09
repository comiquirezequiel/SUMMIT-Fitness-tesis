"""Con la cámara apagada desde el panel, el servicio igual hace las altas: la prende solo para eso y la vuelve a soltar."""
import unittest
from unittest import mock

import servicio
from facial.config import Config


class PuenteFalso:
    """Recepción dejó la cámara apagada; después de los pedidos de la lista, la prende."""

    def __init__(self, pedidos, prestada=False):
        self.encendida = False
        self.prestada = prestada
        self.caido = False
        self._pedidos = list(pedidos)
        self.fases = []
        self.reenvios = 0

    def sin_summit(self, ahora):
        return self.caido

    def tic(self, fase, mensaje, ahora):
        self.fases.append(fase)
        return False

    def pedido_pendiente(self, ahora, cada_s=1.0):
        if self._pedidos:
            return self._pedidos.pop(0)
        self.encendida = True
        return None

    def olvidados(self):
        return []

    def reintentar(self, ahora):
        return []

    def reenviar_estado(self):
        self.reenvios += 1

    def recargar_galeria(self):
        pass


class ClienteFalso:
    def __init__(self):
        self.fallados = []

    def fallar(self, id_pedido, mensaje):
        self.fallados.append((id_pedido, mensaje))


ALTA = {"id": "p1", "tipo": "ALTA", "idUsuario": 7, "nombre": "Socio de prueba"}


class TestSinSummit(unittest.TestCase):
    def test_sin_backend_la_suelta_y_la_retoma_cuando_vuelve(self):
        puente = PuenteFalso([])
        puente.encendida = True
        puente.caido = True
        self.assertTrue(servicio.hay_que_soltarla(puente, 0.0))
        vueltas = []

        def pedido_pendiente(ahora, cada_s=1.0):
            vueltas.append(ahora)
            if len(vueltas) >= 3:
                puente.caido = False  # el backend volvió
            return None

        puente.pedido_pendiente = pedido_pendiente
        with mock.patch("builtins.print") as impreso:
            servicio.esperar_encendido(Config(), puente, ClienteFalso(), mock.Mock(), ventana=False)
        self.assertEqual(len(vueltas), 3)
        self.assertFalse(servicio.hay_que_soltarla(puente, 0.0))
        self.assertIn("Sin conexión con SUMMIT", impreso.call_args_list[0].args[0])


class TestAltaConLaCamaraApagada(unittest.TestCase):
    def setUp(self):
        self.cliente = ClienteFalso()
        self.camara = mock.Mock()

    def test_la_prende_solo_para_el_alta_y_la_vuelve_a_soltar(self):
        puente = PuenteFalso([ALTA])
        with mock.patch.object(servicio, "abrir_una_vez", return_value=(self.camara, "")) as abrir, \
                mock.patch.object(servicio, "atender_pedido") as atender:
            servicio.esperar_encendido(Config(), puente, self.cliente, mock.Mock(), ventana=False)
        abrir.assert_called_once()
        atender.assert_called_once()
        self.assertIs(atender.call_args.args[2], self.camara)  # el alta usa la cámara recién abierta
        self.camara.detener.assert_called_once()  # y la suelta al terminar
        self.assertEqual(self.cliente.fallados, [])
        self.assertEqual(puente.fases.count(servicio.APAGADA), 2)  # avisa que quedó apagada antes y después

    def test_si_la_camara_no_abre_el_alta_falla_con_el_motivo(self):
        puente = PuenteFalso([ALTA])
        with mock.patch.object(servicio, "abrir_una_vez", return_value=(None, "La cámara no entrega imágenes")), \
                mock.patch.object(servicio, "atender_pedido") as atender:
            servicio.esperar_encendido(Config(), puente, self.cliente, mock.Mock(), ventana=False)
        atender.assert_not_called()
        self.assertEqual(len(self.cliente.fallados), 1)
        self.assertIn("no responde", self.cliente.fallados[0][1])

    def test_prestada_para_una_foto_no_hace_el_alta(self):
        puente = PuenteFalso([ALTA], prestada=True)
        with mock.patch.object(servicio, "abrir_una_vez") as abrir:
            servicio.esperar_encendido(Config(), puente, self.cliente, mock.Mock(), ventana=False)
        abrir.assert_not_called()
        self.assertIn("foto", self.cliente.fallados[0][1])

    def test_atender_pedido_hace_que_summit_vea_el_estado_de_nuevo(self):
        puente = PuenteFalso([])
        with mock.patch.object(servicio.pedidos, "atender", return_value=servicio.pedidos.LISTO), \
                mock.patch.object(servicio, "SesionCaptura"):
            servicio.atender_pedido(ALTA, Config(), self.camara, mock.Mock(), self.cliente, puente, False)
        self.assertEqual(puente.reenvios, 1)


if __name__ == "__main__":
    unittest.main()
