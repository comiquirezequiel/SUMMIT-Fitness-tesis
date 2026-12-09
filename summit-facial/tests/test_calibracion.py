import unittest

from calibracion import analizar, histograma, histograma_cuadro, informe


def fila(tipo, puntaje, margen="", inmediata="0", mejor_cuadro=""):
    return {"fecha_hora": "2026-11-22T10:00:00", "tipo": tipo, "puntaje": puntaje, "margen": margen,
            "inmediata": inmediata, "mejor_cuadro": mejor_cuadro}


class TestUmbralDelPromedio(unittest.TestCase):
    def test_con_hueco_sugiere_el_punto_medio_y_dice_si_el_umbral_esta_dentro(self):
        filas = [fila("RECONOCIDO", p) for p in ("0.70", "0.80", "0.90")] + \
                [fila("SIN_RESPUESTA", p) for p in ("0.10", "0.30")]
        a = analizar(filas, 0.45)
        sugerido, texto = a.sugerencia()
        self.assertEqual(sugerido, 0.5)
        self.assertIn("dentro del hueco", texto)
        self.assertIn("FUERA", analizar(filas, 0.75).sugerencia()[1])

    def test_si_se_superponen_no_sugiere_y_apunta_al_alta(self):
        a = analizar([fila("RECONOCIDO", "0.70"), fila("SIN_RESPUESTA", "0.72")], 0.45)
        sugerido, texto = a.sugerencia()
        self.assertIsNone(sugerido)
        self.assertIn("alta", texto)

    def test_lee_los_registros_de_antes_con_el_nombre_viejo(self):
        a = analizar([fila("RECONOCIDO", "0.70"), {"fecha_hora": "2026-11-20T10:00:00", "tipo": "NO_RECONOCIDO",
                                                    "puntaje": "0.30", "margen": "", "rapida": "1"}], 0.45)
        self.assertEqual(list(a.sin_respuesta), [0.30])
        self.assertEqual(len(a.cuadros_sin_respuesta), 0)  # antes no se anotaba el mejor cuadro
        self.assertIn("sin datos (el registro es de antes de esta regla)", informe(analizar(
            [{"fecha_hora": "2026-11-20T10:00:00", "tipo": "RECONOCIDO", "puntaje": "0.7", "margen": "", "rapida": "1"}],
            0.45, 0.70), "prueba"))

    def test_con_pocos_datos_avisa_que_es_orientativo(self):
        a = analizar([fila("RECONOCIDO", "0.8", margen="0.3"), fila("SIN_RESPUESTA", "0.2")], 0.45)
        self.assertEqual(len(a.margenes), 1)
        texto = informe(a, "prueba")
        self.assertIn("orientativo", texto)
        self.assertNotIn("Umbral de un cuadro", texto)  # sin umbral_inmediato no se revisa
        self.assertTrue(any("<- umbral" in linea for linea in histograma(analizar(
            [fila("RECONOCIDO", "0.46")], 0.45))))

    def test_sin_datos_de_un_grupo(self):
        self.assertIsNone(analizar([fila("RECONOCIDO", "0.8")], 0.45).sugerencia()[0])


class TestUmbralDeUnCuadro(unittest.TestCase):
    def filas(self, mejor_cuadro_sin_respuesta):
        return [fila("RECONOCIDO", "0.82", inmediata="1", mejor_cuadro="0.82"),
                fila("RECONOCIDO", "0.55", mejor_cuadro="0.61"),
                fila("SIN_RESPUESTA", "0.30", mejor_cuadro=mejor_cuadro_sin_respuesta)]

    def test_con_margen_lo_dice(self):
        a = analizar(self.filas("0.48"), 0.45, 0.70)
        self.assertEqual(list(a.inmediatos), [0.82])
        texto = a.revision_inmediato()
        self.assertIn("Hay margen", texto)
        self.assertIn("0.48", texto)

    def test_si_alguien_sin_respuesta_quedo_cerca_avisa(self):
        self.assertIn("Cuidado", analizar(self.filas("0.67"), 0.45, 0.70).revision_inmediato())
        # Lo pasó, pero sin margen sobre el segundo socio: también avisa
        self.assertIn("Cuidado", analizar(self.filas("0.74"), 0.45, 0.70).revision_inmediato())

    def test_sin_datos_no_revisa(self):
        a = analizar([fila("RECONOCIDO", "0.82", inmediata="1")], 0.45, 0.70)
        self.assertIn("no se puede revisar", a.revision_inmediato())

    def test_el_informe_trae_la_seccion_y_su_histograma(self):
        a = analizar(self.filas("0.48"), 0.45, 0.70)
        texto = informe(a, "prueba")
        self.assertIn("## Umbral de un cuadro (umbral_inmediato = 0.70)", texto)
        self.assertIn("Reconocidos en un solo cuadro: 1 de 2 (50%)", texto)
        self.assertTrue(any("<- umbral" in linea for linea in histograma_cuadro(a)))


if __name__ == "__main__":
    unittest.main()
