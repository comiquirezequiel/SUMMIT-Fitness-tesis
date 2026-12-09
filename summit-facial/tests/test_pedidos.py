import unittest

import numpy as np

from facial import pedidos
from facial.alta import CapturasAlta, PasoCaptura
from facial.summit import ErrorSummit
from facial.vision import DIMENSION


class ClienteFalso:
    def __init__(self, cancelar_en_progreso: int | None = None):
        self.llamadas = []
        self._cancelar_en = cancelar_en_progreso

    def progreso(self, id_pedido, mensaje, hechas, total):
        self.llamadas.append(("progreso", mensaje, hechas, total))
        if self._cancelar_en is not None and len(self.llamadas) >= self._cancelar_en:
            raise ErrorSummit("Recepción canceló el pedido", 400)

    def completar_alta(self, id_pedido, vectores, foto, parecidos=()):
        self.parecidos = list(parecidos)
        self.llamadas.append(("alta", len(vectores), foto))

    def fallar(self, id_pedido, mensaje):
        self.llamadas.append(("error", mensaje))


class SesionFalsa:
    """Acepta una captura cada dos cuadros; con 'abandona' nunca completa y termina como abandonada."""

    def __init__(self, cantidad=3, abandona=False):
        self.capturas = CapturasAlta(cantidad, 0.6)
        self._abandona = abandona
        self.foto = None
        self.aviso = ""
        self._cuadros = 0

    @property
    def completa(self):
        return self.capturas.completa

    @property
    def terminada(self):
        return self.completa or (self._abandona and self._cuadros >= 4)

    def aviso_activo(self, ahora):
        return False

    def procesar(self, cuadro, ahora):
        self._cuadros += 1
        if self._abandona:
            return PasoCaptura("Mirá de frente a la cámara", None, False)
        if self._cuadros % 2 == 0:
            v = np.zeros(DIMENSION, np.float32)
            v[0] = 1
            self.capturas.agregar(v)
            self.foto = b"jpg"
            return PasoCaptura("Lista", None, True)
        return PasoCaptura("Quedate quieto", None, False)


def reloj(paso=0.1):
    t = [0.0]

    def ahora():
        t[0] += paso
        return t[0]
    return ahora


ALTA = {"id": "p1", "tipo": "ALTA", "idUsuario": 7, "nombre": "Ana"}


class TestAtenderPedido(unittest.TestCase):
    def test_alta_completa_manda_los_vectores_y_la_foto(self):
        c = ClienteFalso()
        r = pedidos.atender(ALTA, c, SesionFalsa(3), lambda: "cuadro", reloj(), log=lambda *_: None)
        self.assertEqual(r, pedidos.LISTO)
        self.assertEqual(c.llamadas[-1], ("alta", 3, b"jpg"))
        self.assertTrue(any(l[0] == "progreso" for l in c.llamadas))
        self.assertEqual(c.llamadas[0][3], 3)  # total de capturas

    def test_con_el_alta_van_los_que_se_parecen(self):
        c = ClienteFalso()
        pedidos.atender(ALTA, c, SesionFalsa(3), lambda: "cuadro", reloj(), log=lambda *_: None,
                        buscar_parecidos=lambda vectores: [(9, 0.61)] if len(vectores) == 3 else [])
        self.assertEqual(c.parecidos, [(9, 0.61)])

    def test_si_recepcion_cancela_deja_de_capturar(self):
        c = ClienteFalso(cancelar_en_progreso=2)
        r = pedidos.atender(ALTA, c, SesionFalsa(5), lambda: "cuadro", reloj(), log=lambda *_: None)
        self.assertEqual(r, pedidos.CANCELADO)
        self.assertFalse(any(l[0] in ("alta", "error") for l in c.llamadas))

    def test_alta_que_no_se_logra_avisa_el_error(self):
        c = ClienteFalso()
        r = pedidos.atender(ALTA, c, SesionFalsa(3, abandona=True), lambda: "cuadro", reloj(), log=lambda *_: None)
        self.assertEqual(r, pedidos.ERROR)
        self.assertIn("pareja", c.llamadas[-1][1])

    def test_se_acaba_el_tiempo(self):
        c = ClienteFalso()
        r = pedidos.atender(ALTA, c, SesionFalsa(3), lambda: None, reloj(1.0), tiempo_max=5, log=lambda *_: None)
        self.assertEqual(r, pedidos.ERROR)
        self.assertIn("tiempo", c.llamadas[-1][1])

    def test_no_repite_el_mismo_mensaje_en_cada_cuadro(self):
        c = ClienteFalso()
        sesion = SesionFalsa(3, abandona=True)
        pedidos.atender(ALTA, c, sesion, lambda: "cuadro", reloj(0.1), log=lambda *_: None)
        progresos = [l for l in c.llamadas if l[0] == "progreso"]
        self.assertEqual(len(progresos), 1)  # 4 cuadros con el mismo mensaje en menos de 2 s


if __name__ == "__main__":
    unittest.main()
