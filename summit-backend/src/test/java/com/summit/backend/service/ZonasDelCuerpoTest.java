package com.summit.backend.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El diccionario de patologías → etiquetas del catálogo que usa la regla firme (sin IA). Los casos salen de las
 * patologías de los aptos de prueba: antes, solo marcaban algo si mencionaban la etiqueta tal cual.
 */
class ZonasDelCuerpoTest {

    @Test
    void reconoceLosSinonimosDeCadaZona() {
        assertThat(ZonasDelCuerpo.de("Condromalacia rotuliana bilateral")).containsExactly("RODILLA");
        assertThat(ZonasDelCuerpo.de("Meniscectomía parcial de rodilla derecha")).containsExactly("RODILLA");
        assertThat(ZonasDelCuerpo.de("Post quirúrgico de LCA")).containsExactly("RODILLA");
        assertThat(ZonasDelCuerpo.de("Lumbalgia crónica")).containsExactly("LUMBAR");
        assertThat(ZonasDelCuerpo.de("Hernia de disco L4-L5")).containsExactly("LUMBAR");      // de la columna, no abdominal
        assertThat(ZonasDelCuerpo.de("Hernia inguinal operada")).containsExactly("HERNIA");
        assertThat(ZonasDelCuerpo.de("Tendinitis del manguito rotador")).containsExactly("HOMBRO");
        assertThat(ZonasDelCuerpo.de("Cervicalgia por contractura")).containsExactly("CERVICAL");
        assertThat(ZonasDelCuerpo.de("Asma persistente moderada")).containsExactly("ASMA");
        assertThat(ZonasDelCuerpo.de("Enfermedad pulmonar obstructiva crónica leve")).containsExactly("ASMA");
    }

    @Test
    void reconoceCondicionesQueNoSonDeUnaZona() {
        assertThat(ZonasDelCuerpo.de("Hipertensión arterial controlada con medicación")).containsExactly("CARDIACO");
        assertThat(ZonasDelCuerpo.de("HTA")).containsExactly("CARDIACO");
        assertThat(ZonasDelCuerpo.de("Enfermedad coronaria con angioplastia y colocación de stent")).containsExactly("CARDIACO");
        assertThat(ZonasDelCuerpo.de("Sind. Wolff-Parkinson-White")).containsExactly("CARDIACO");
        assertThat(ZonasDelCuerpo.de("Embarazo de 20 semanas")).containsExactly("EMBARAZO");
    }

    @Test
    void noMarcaLoQueNoTieneRelacionNiLoQueDiceQueEstaNormal() {
        // Los casos en que la IA asignaba zonas sin relación (dislipidemia con las 6 zonas, diabetes con LUMBAR)
        for (String p : List.of("Dislipidemia mixta en tratamiento", "Hipotiroidismo", "Dermatitis atópica",
                "Rinitis alérgica", "Migraña sin aura", "Celiaquía", "Soplo funcional")) {
            assertThat(ZonasDelCuerpo.de(p)).as(p).isEmpty();
        }
        assertThat(ZonasDelCuerpo.de("Auscultación cardíaca y respiratoria normal")).isEmpty();
        assertThat(ZonasDelCuerpo.de("Rodilla sin alteraciones")).isEmpty();
        // Palabras que contienen una raíz pero no son la zona
        assertThat(ZonasDelCuerpo.de("Asma persistente")).containsExactly("ASMA");          // persisTENTe no es stent
        assertThat(ZonasDelCuerpo.de("Hombre de 45 años con diabetes")).containsExactly("DIABETES"); // hombre no es hombro
        assertThat(ZonasDelCuerpo.de("Rótulos del formulario")).isEmpty();                   // rótulo no es rótula
        assertThat(ZonasDelCuerpo.de(null)).isEmpty();
    }

    @Test
    void coincidePorTextoOPorSinonimo() {
        assertThat(ZonasDelCuerpo.coincide("Condromalacia rotuliana", "RODILLA")).isTrue();
        assertThat(ZonasDelCuerpo.coincide("Dolor de rodilla", "rodilla")).isTrue();
        assertThat(ZonasDelCuerpo.coincide("Esguince de tobillo derecho", "TOBILLO")).isTrue();
        assertThat(ZonasDelCuerpo.coincide("Esguince de tobillo derecho", "RODILLA")).isFalse();
        // Una etiqueta nueva del gimnasio que el diccionario no conoce: alcanza con que la patología la mencione
        assertThat(ZonasDelCuerpo.coincide("Fractura de mano derecha", "MANO")).isTrue();
        // Las etiquetas conocidas las decide el diccionario, no el texto: la hernia de disco no es HERNIA (abdominal)
        // y "sin alteraciones" no marca nada aunque nombre la zona
        assertThat(ZonasDelCuerpo.coincide("Hernia de disco L5-S1", "HERNIA")).isFalse();
        assertThat(ZonasDelCuerpo.coincide("Rodilla sin alteraciones", "RODILLA")).isFalse();
        assertThat(ZonasDelCuerpo.coincide("", "RODILLA")).isFalse();
    }

    @Test
    void lasZonasDeUnaLecturaSonSoloLasQueUsaElCatalogo() {
        List<String> catalogo = List.of("ASMA", "CARDIACO", "CERVICAL", "HERNIA", "HOMBRO", "LUMBAR", "RODILLA");
        assertThat(AsistenteIaService.zonasDe(List.of("Hernia de disco L4-L5", "Hipertensión arterial"), catalogo))
                .containsExactly("CARDIACO", "LUMBAR");
        assertThat(AsistenteIaService.zonasDe(List.of("Dislipidemia mixta"), catalogo)).isEmpty();
    }

    /**
     * Las patologías e indicaciones de src/test/resources/patologias_simuladas.tsv, escritas como aparecen en los aptos: cada
     * una tiene que dar exactamente las etiquetas esperadas (ni de menos, que dejaría pasar un ejercicio riesgoso,
     * ni de más, que marcaría ejercicios sin motivo). Si falla, lista todos los casos que no dieron.
     */
    @Test
    void detectaLasPatologiasSimuladas() throws IOException {
        List<String> errores = new ArrayList<>();
        int casos = 0;
        try (InputStream in = getClass().getResourceAsStream("/patologias_simuladas.tsv")) {
            assertThat(in).as("patologias_simuladas.tsv").isNotNull();
            for (String linea : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (linea.isBlank() || linea.startsWith("#")) {
                    continue;
                }
                String[] columnas = linea.split("\t", -1);
                Set<String> esperadas = new TreeSet<>();
                if (columnas.length > 1) {
                    Arrays.stream(columnas[1].split(",")).map(String::strip).filter(e -> !e.isEmpty()).forEach(esperadas::add);
                }
                Set<String> obtenidas = new TreeSet<>(ZonasDelCuerpo.de(columnas[0]));
                if (!obtenidas.equals(esperadas)) {
                    errores.add(columnas[0] + ": esperaba " + esperadas + " y dio " + obtenidas);
                }
                casos++;
            }
        }
        assertThat(casos).isGreaterThanOrEqualTo(170);
        assertThat(errores).as("patologías mal detectadas").isEmpty();
    }

    @Test
    void lasIndicacionesMarcanSoloMovimientos() {
        // "cargas sobre los hombros" no es un hombro lesionado: no tiene que bloquear los 37 ejercicios de HOMBRO
        assertThat(ZonasDelCuerpo.coincide("Evitar cargas sobre los hombros", "HOMBRO")).isFalse();
        assertThat(ZonasDelCuerpo.coincide("Evitar cargas sobre los hombros", "CARGA_HOMBROS")).isTrue();
        assertThat(ZonasDelCuerpo.movimientosDe("Evitar peso muerto y cargas axiales")).containsExactly("CARGA_AXIAL");
        assertThat(ZonasDelCuerpo.movimientosDe("Controlar la glucemia")).isEmpty();
        assertThat(ZonasDelCuerpo.movimientos()).contains("CARGA_AXIAL", "SOBRE_CABEZA", "AGARRE");
    }

    @Test
    void lasEtiquetasConTildeSonDePrecaucionYNoDeEvitar() {
        // "~RODILLA": el curl femoral con una condromalacia se puede hacer con cuidado (aviso amarillo, sin confirmar)
        assertThat(ZonasDelCuerpo.coincide("Condromalacia rotuliana", "~RODILLA")).isFalse();
        assertThat(RutinaService.etiquetasDePrecaucion("~RODILLA,HERNIA,~CARDIACO")).isEqualTo("RODILLA,CARDIACO");
        assertThat(RutinaService.etiquetasDePrecaucion("HERNIA")).isEmpty();
        // La aducción: precaución con artrosis, evitar con prótesis
        assertThat(ZonasDelCuerpo.de("Artrosis de cadera grado I")).doesNotContain("CADERA_PROTESIS");
        assertThat(ZonasDelCuerpo.de("Prótesis de cadera derecha")).contains("CADERA_PROTESIS");
    }

    @Test
    void lasCondicionesGeneralesTraenUnAviso() {
        assertThat(ZonasDelCuerpo.aviso("ASMA")).contains("broncodilatador");
        assertThat(ZonasDelCuerpo.aviso("RODILLA")).isNull();
    }

    @Test
    void lasEnfermedadesAgudasTienenSuAviso() {
        assertThat(ZonasDelCuerpo.condicionesDe("Dengue sin signos de alarma")).containsExactly("DENGUE");
        assertThat(ZonasDelCuerpo.condicionesDe("CIE-10 A90")).containsExactly("DENGUE");
        assertThat(ZonasDelCuerpo.condicionesDe("Síndrome gripal")).containsExactly("INFECCION_RESPIRATORIA");
        assertThat(ZonasDelCuerpo.condicionesDe("COVID-19 (hisopado positivo)")).containsExactly("INFECCION_RESPIRATORIA");
        assertThat(ZonasDelCuerpo.condicionesDe("Bronquitis aguda")).containsExactly("INFECCION_RESPIRATORIA");
        assertThat(ZonasDelCuerpo.de("Bronquitis aguda")).isEmpty();   // no marca ejercicios
        assertThat(ZonasDelCuerpo.de("Bronquitis crónica")).containsExactly("ASMA");
        assertThat(ZonasDelCuerpo.condicionesDe("Bronquitis crónica")).isEmpty();
        // "Anginas" es la amigdalitis, no la angina de pecho
        assertThat(ZonasDelCuerpo.de("Anginas")).isEmpty();
        assertThat(ZonasDelCuerpo.condicionesDe("Anginas")).containsExactly("GARGANTA");
        assertThat(ZonasDelCuerpo.de("Angina de pecho estable")).containsExactly("CARDIACO");
        assertThat(ZonasDelCuerpo.de("Esguince de tobillo derecho grado I-II")).containsExactly("TOBILLO");
        for (String etiqueta : List.of("DENGUE", "INFECCION_RESPIRATORIA", "GARGANTA", "OIDO", "GASTROENTERITIS", "VARICELA",
                "CONJUNTIVITIS", "MIGRANA", "INFECCION_URINARIA", "MONONUCLEOSIS", "CELIAQUIA", "HIPOTIROIDISMO", "DISLIPEMIA",
                "TOBILLO")) {
            assertThat(ZonasDelCuerpo.aviso(etiqueta)).as(etiqueta).isNotBlank();
        }
        assertThat(ZonasDelCuerpo.condicionesDe("Sin antecedentes de dengue")).isEmpty();
        assertThat(ZonasDelCuerpo.avisosDe("Esguince de tobillo y asma")).containsExactly(ZonasDelCuerpo.aviso("TOBILLO"), ZonasDelCuerpo.aviso("ASMA"));
    }
}
