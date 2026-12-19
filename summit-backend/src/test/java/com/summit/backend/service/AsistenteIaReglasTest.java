package com.summit.backend.service;

import com.summit.backend.dto.AnalisisCertificadoDTO;
import com.summit.backend.service.ocr.ParserCertificado;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reglas exactas con las que el asistente de IA revisa lo que leyó de un certificado (AsistenteIaService.advertencias):
 * no dependen del modelo, así que se prueban sin Ollama.
 */
class AsistenteIaReglasTest {

    private static final LocalDate HACE_UN_MES = LocalDate.now().minusDays(30);

    private static List<String> revisar(String dniSocio, String dniLeido, Boolean apto, LocalDate emision, String fechaLeida,
                                        String matricula) {
        return AsistenteIaService.advertencias(dniSocio, "Juan Pérez", dniLeido, apto, emision, fechaLeida, matricula);
    }

    @Test
    void unCertificadoEnRegla() {
        assertThat(revisar("30111222", "30111222", true, HACE_UN_MES, null, "MP 12345")).isEmpty();
    }

    @Test
    void elDniSeComparaSoloPorLosNumeros() {
        assertThat(revisar("30.111.222", "30111222", true, HACE_UN_MES, null, "MP 12345")).isEmpty();
    }

    @Test
    void avisaSiEsDeOtraPersona() {
        assertThat(revisar("30111222", "40999888", true, HACE_UN_MES, null, "MP 12345"))
                .singleElement().asString().contains("otra persona").contains("40999888");
    }

    @Test
    void siNoSeLeyoElDniNoAcusaEnFalso() {
        assertThat(revisar("30111222", "", true, HACE_UN_MES, null, "MP 12345")).isEmpty();
    }

    @Test
    void avisaSiDiceQueNoEstaApto() {
        assertThat(revisar("30111222", "30111222", false, HACE_UN_MES, null, "MP 12345"))
                .anyMatch(a -> a.contains("NO está apto"));
    }

    @Test
    void avisaSiTieneMasDeUnAnio() {
        assertThat(revisar("30111222", "30111222", true, LocalDate.now().minusDays(400), null, "MP 12345"))
                .anyMatch(a -> a.contains("más de un año"));
    }

    @Test
    void distingueUnaFechaFuturaDeUnaQueNoExiste() {
        assertThat(revisar("30111222", "30111222", true, null, LocalDate.now().plusDays(10).toString(), "MP 12345"))
                .anyMatch(a -> a.contains("posterior a hoy"));
        assertThat(revisar("30111222", "30111222", true, null, "2026-02-31", "MP 12345"))
                .anyMatch(a -> a.contains("no existe en el calendario") && a.contains("31/02/2026"));
        assertThat(revisar("30111222", "30111222", true, null, "", "MP 12345"))
                .anyMatch(a -> a.contains("No se pudo leer la fecha"));
    }

    @Test
    void pideLaMatriculaDelMedicoConNumero() {
        assertThat(revisar("30111222", "30111222", true, HACE_UN_MES, null, ""))
                .anyMatch(a -> a.contains("No figura la matrícula"));
        assertThat(revisar("30111222", "30111222", true, HACE_UN_MES, null, "Dr. Gómez"))
                .anyMatch(a -> a.contains("no tiene número"));
    }

    @Test
    void aceptaLaFechaEscritaComoDiaMesAnio() {
        assertThat(AsistenteIaService.fechaEnIso("6/10/2026")).isEqualTo("2026-10-06");
        assertThat(AsistenteIaService.fechaEnIso("06-10-2026")).isEqualTo("2026-10-06");
        // Una fecha imposible se convierte igual: advertencias(...) avisa después que no existe en el calendario
        assertThat(AsistenteIaService.fechaEnIso("31/02/2027")).isEqualTo("2027-02-31");
        assertThat(AsistenteIaService.fechaEnIso("2026-10-06")).isEqualTo("2026-10-06");
        assertThat(AsistenteIaService.fechaEnIso("octubre")).isEqualTo("octubre");
        assertThat(AsistenteIaService.fechaEnIso(null)).isNull();
    }

    @Test
    void descartaUnDniQueNoTieneSieteUOchoDigitos() {
        assertThat(AsistenteIaService.dniValido("30111222")).isEqualTo("30111222");
        assertThat(AsistenteIaService.dniValido("9111222")).isEqualTo("9111222");
        assertThat(AsistenteIaService.dniValido("301112223")).isEmpty();
        assertThat(AsistenteIaService.dniValido("3011")).isEmpty();
        assertThat(AsistenteIaService.dniValido("")).isEmpty();
    }

    @Test
    void noTomaComoPatologiaLosSignosVitalesNiLasNegaciones() {
        assertThat(List.of("TA 115/75 mmHg", "FC 67 lpm", "No se constatan alteraciones", "Sin patologías", "Ninguna"))
                .allMatch(AsistenteIaService::noEsPatologia);
        assertThat(List.of("Hipertensión arterial", "Condromalacia rotuliana bilateral", "Asma", "Taquicardia sinusal",
                "Hipertensión arterial no controlada (170/105 mmHg)"))
                .noneMatch(AsistenteIaService::noEsPatologia);
        assertThat(List.of("110/70 mmHg", "Tensión arterial: 130/80"))
                .allMatch(AsistenteIaService::noEsPatologia);
    }

    @Test
    void noTomaComoPatologiaUnaFraseQueDiceQueNoHayNada() {
        // La lectura del apto #35 de la auditoría clínica (dolor precordial, NO APTO) devolvió "no hay enfermedad"
        assertThat(List.of("no hay enfermedad", "No tiene patologías", "Sano")).allMatch(AsistenteIaService::noEsPatologia);
        assertThat(AsistenteIaService.noEsPatologia("Sacroileítis")).isFalse();
    }

    @Test
    void sinImpactoEsUnaIndicacionPeroSinRestriccionesNo() {
        assertThat(List.of("Sin impacto", "Sin saltos", "Evitar cargas axiales")).noneMatch(AsistenteIaService::noEsIndicacion);
        assertThat(List.of("Sin restricciones", "No se mencionan", "Ninguna")).allMatch(AsistenteIaService::noEsIndicacion);
    }

    @Test
    void elCampoDePatologiasLlevaLasIndicacionesQueLaReglaPuedeAplicar() {
        // Auditoría clínica, apto #50: con la indicación en el campo, la regla bloquea la sentadilla con barra
        assertThat(AsistenteIaService.observaciones(List.of("Cervicalgia crónica por rectificación cervical"),
                List.of("Evitar press tras nuca y cargas sobre los hombros", "Elongar a diario")))
                .isEqualTo("Cervicalgia crónica por rectificación cervical, Evitar press tras nuca y cargas sobre los hombros");
        assertThat(AsistenteIaService.observaciones(List.of("Asma bronquial"), List.of("Tener broncodilatador disponible")))
                .isEqualTo("Asma bronquial");
    }

    @Test
    void unCertificadoQueSeLeeMalPideRevision() {
        // Auditoría clínica: los aptos de calidad 5 a 10 superan los 340 caracteres legibles; los mal leídos, 60
        List<com.summit.backend.service.ocr.LineaOcr> bien = List.of(
                new com.summit.backend.service.ocr.LineaOcr("x".repeat(350), 0.95, 0, 0, 1, 1));
        List<com.summit.backend.service.ocr.LineaOcr> mal = List.of(
                new com.summit.backend.service.ocr.LineaOcr("Certificado de aptitud", 0.9, 0, 0, 1, 1),
                new com.summit.backend.service.ocr.LineaOcr("x".repeat(400), 0.6, 0, 0, 1, 1));   // mucho texto, poca confianza
        assertThat(AsistenteIaService.seLeeMal(bien)).isFalse();
        assertThat(AsistenteIaService.seLeeMal(mal)).isTrue();
        assertThat(AsistenteIaService.seLeeMal(List.of())).isTrue();
        assertThat(AsistenteIaService.seLeeMal(null)).isFalse();   // sin OCR no se sabe
    }

    @Test
    void elCaminoRapidoNecesitaLosCincoDatosCriticos() {
        var completo = new com.summit.backend.service.ocr.ParserCertificado.DatosLeidos(
                "Juan Pérez", "30111222", "M.P. 1234", true, "2026-10-06", List.of());
        assertThat(AsistenteIaService.tieneDatosCriticos(completo)).isTrue();
        var sinApto = new com.summit.backend.service.ocr.ParserCertificado.DatosLeidos(
                "Juan Pérez", "30111222", "M.P. 1234", null, "2026-10-06", List.of());
        assertThat(AsistenteIaService.tieneDatosCriticos(sinApto)).isFalse();
        var sinMatricula = new com.summit.backend.service.ocr.ParserCertificado.DatosLeidos(
                "Juan Pérez", "30111222", null, true, "2026-10-06", List.of());
        assertThat(AsistenteIaService.tieneDatosCriticos(sinMatricula)).isFalse();
    }

    @Test
    void elResumenSeArmaConLosDatosLeidos() {
        assertThat(AsistenteIaService.resumen(true, List.of("Asma"), List.of("Entrada en calor prolongada")))
                .isEqualTo("Apto para la actividad física. Patologías: Asma. Indicaciones: Entrada en calor prolongada. "
                        + "En el gimnasio: " + ZonasDelCuerpo.aviso("ASMA"));
        assertThat(AsistenteIaService.resumen(false, List.of(), List.of()))
                .isEqualTo("NO apto para la actividad física. Sin patologías indicadas.");
    }

    // ---------- Lo que la IA confundía en el set sintético de 50 certificados del 16/12 ----------

    private static AnalisisCertificadoDTO lecturaApta() {
        return AnalisisCertificadoDTO.builder().apto(true).advertencias(List.of()).patologias(List.of("Síndrome gripal"))
                .restricciones(List.of()).resumen("Apto.").build();
    }

    @Test
    void unNoAptoEscritoGanaSobreElAptoDeLaIa() {
        AnalisisCertificadoDTO r = AsistenteIaService.conAptoDelTexto(lecturaApta(), false);
        assertThat(r.apto()).isFalse();
        assertThat(r.revisionRecomendada()).isTrue();
        assertThat(r.advertencias()).contains(AsistenteIaService.AVISO_NO_APTO_ESCRITO,
                "El certificado indica que NO está apto para la actividad física");
        assertThat(r.resumen()).startsWith("NO apto");
        // Si el texto no dice nada (o dice apto), queda lo que leyó la IA
        assertThat(AsistenteIaService.conAptoDelTexto(lecturaApta(), null).apto()).isTrue();
        assertThat(AsistenteIaService.conAptoDelTexto(lecturaApta(), true).apto()).isTrue();
    }

    @Test
    void loQueFaltaEnLaCapaDeTextoSeTomaDeLaHoja() {
        var texto = new ParserCertificado.DatosLeidos("Guadalupe Navarro", "41964784", null, true, "2024-11-08", List.of());
        var hoja = new ParserCertificado.DatosLeidos("Guadalupe Navarro", "41964784", "M.P. 5396", true, "2024-11-09", List.of());
        var juntos = AsistenteIaService.completarConLaHoja(texto, hoja);
        assertThat(juntos.medicoMatricula()).isEqualTo("M.P. 5396");
        assertThat(juntos.fechaIso()).isEqualTo("2024-11-08");   // lo de la capa de texto no se toca
        assertThat(AsistenteIaService.completarConLaHoja(texto, null)).isSameAs(texto);
    }

    @Test
    void lasReglasCompletanLoQueElModeloNoEncontro() {
        assertThat(AsistenteIaService.juntar(List.of(), List.of("lumbalgia aguda"), 10)).containsExactly("lumbalgia aguda");
        // Si el modelo ya la tiene (con otras palabras), no se repite
        assertThat(AsistenteIaService.juntar(List.of("cuadro de lumbalgia"), List.of("lumbalgia aguda"), 10))
                .containsExactly("cuadro de lumbalgia");
        assertThat(AsistenteIaService.juntar(List.of("Asma"), List.of("Diabetes tipo 2"), 10)).containsExactly("Asma", "Diabetes tipo 2");
        // La regla dice lo mismo pero más completo: queda la de la regla
        assertThat(AsistenteIaService.juntar(List.of("dengue", "Asma"), List.of("dengue sin signos de alarma"), 10))
                .containsExactly("dengue sin signos de alarma", "Asma");
    }

    @Test
    void limpiaLosCodigosCie10() {
        assertThat(AsistenteIaService.codigoCieLimpio("CIE-10 G43.O")).isEqualTo("CIE-10 G43.0");
        assertThat(AsistenteIaService.codigoCieLimpio("C1E-10 E78.2")).isEqualTo("CIE-10 E78.2");
        assertThat(AsistenteIaService.codigoCieLimpio("Lumbalgia aguda")).isEqualTo("Lumbalgia aguda");
        assertThat(AsistenteIaService.noEsPatologia("en buen estado de salud")).isTrue();
    }

    // ---------- Lote de 100 del 17/12: el reposo es apto, recomendaciones por enfermedad, nombres que no son ----------

    @Test
    void unReposoEsAptoYAvisaHastaCuando() {
        AnalisisCertificadoDTO noApto = AnalisisCertificadoDTO.builder().apto(false)
                .advertencias(List.of(AsistenteIaService.NO_APTO)).patologias(List.of("Dengue sin signos de alarma"))
                .restricciones(List.of("Reposo escolar por 5 días", "Evitar antiinflamatorios")).resumen("").build();
        ParserCertificado.Reposo reposo = new ParserCertificado.Reposo(5, java.time.LocalDate.of(2026, 3, 5),
                java.time.LocalDate.of(2026, 3, 10));
        AnalisisCertificadoDTO r = AsistenteIaService.conReposo(noApto, reposo, false);
        assertThat(r.apto()).isTrue();
        assertThat(r.advertencias()).containsExactly(
                "Reposo de 5 días a partir del 05/03/2026: puede volver a entrenar desde el 10/03/2026 (esa fecha ya pasó)");
        assertThat(r.restricciones()).containsExactly("Reposo de 5 días: puede entrenar desde el 10/03/2026", "Evitar antiinflamatorios");
        assertThat(r.resumen()).startsWith("Apto para la actividad física.").contains("En el gimnasio: Dengue:");
        // Un NO APTO escrito no se toca
        assertThat(AsistenteIaService.conReposo(noApto, reposo, true).apto()).isFalse();
        // Sin reposo, nada cambia
        assertThat(AsistenteIaService.conReposo(noApto, null, false)).isSameAs(noApto);
    }

    @Test
    void lasEnfermedadesAgudasTraenQueEvitarEnElGimnasio() {
        assertThat(AsistenteIaService.conRecomendaciones("Apto.", List.of("dengue sin signos de alarma")))
                .startsWith("Apto. En el gimnasio: Dengue: no entrenar hasta el alta médica");
        assertThat(AsistenteIaService.conRecomendaciones("Apto.", List.of("Varicela", "COVID-19 (hisopado positivo)")))
                .contains("Varicela: contagia", "Gripe, COVID o bronquitis:");
        assertThat(AsistenteIaService.conRecomendaciones("Apto.", List.of())).isEqualTo("Apto.");
        // No se repite si ya estaba
        String una = AsistenteIaService.conRecomendaciones("Apto.", List.of("Otitis media aguda"));
        assertThat(AsistenteIaService.conRecomendaciones(una, List.of("Otitis media aguda"))).isEqualTo(una);
    }

}
