package com.summit.backend.service.ocr;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reglas del camino rápido (ParserCertificado), con renglones como los que devuelve el OCR en certificados reales
 * de prueba: un formulario con casilla, uno que dice NO APTO, una lista de diagnósticos y errores típicos del OCR.
 */
class ParserCertificadoTest {

    private static List<LineaOcr> renglones(String... textos) {
        return Arrays.stream(textos).map(LineaOcr::deTexto).toList();
    }

    @Test
    void leeUnFormularioConLaCasillaMarcada() {
        ParserCertificado.DatosLeidos d = ParserCertificado.leer(renglones(
                "CERTIFICADO DE APTITUD FÍSICA", "Apellido y nombre:", "Ignacio Juárez", "D.N.I. N.º:", "46.014.320",
                "Certifico haber examinado clínicamente a la persona arriba mencionada, quien al momento del", "examen:",
                "X", "SE ENCUENTRA APTO/A para realizar actividad física",
                "NO SE ENCUENTRA APTO/A para realizar actividad física",
                "Antecedentes / patologías:", "No refiere.", "Restricciones / indicaciones:", "Sin restricciones.",
                "Lugar y fecha:", "Córdoba, 06/10/2026", "Profesional:", "Dra. Silvina Maldonado", "Matrícula:", "M.P. 36.940"));
        assertThat(d.pacienteNombre()).isEqualTo("Ignacio Juárez");
        assertThat(d.pacienteDni()).isEqualTo("46014320");
        assertThat(d.medicoNombre()).isEqualTo("Dra. Silvina Maldonado");
        assertThat(d.medicoMatricula()).isEqualTo("M.P. 36.940");
        assertThat(d.apto()).isTrue();
        assertThat(d.fechaIso()).isEqualTo("2026-10-06");
        assertThat(d.patologias()).isEmpty();
    }

    @Test
    void unFormularioSinMarcaNoSeAdivina() {
        ParserCertificado.DatosLeidos d = ParserCertificado.leer(renglones(
                "SE ENCUENTRA APTO/A para realizar actividad física", "NO SE ENCUENTRA APTO/A para realizar actividad física"));
        assertThat(d.apto()).isNull();
        // La marca que Casillas vio en la imagen decide
        assertThat(ParserCertificado.leer(renglones("SE ENCUENTRA APTO/A para realizar actividad física",
                "[X] NO SE ENCUENTRA APTO/A para realizar actividad física")).apto()).isFalse();
    }

    @Test
    void leeUnNoAptoConSuPatologia() {
        ParserCertificado.DatosLeidos d = ParserCertificado.leer(renglones(
                "CERTIFICADO DE APTITUD FÍSICA",
                "Certifico que la Sra. Daniela Cardozo, DNI 30.498.979, de 66 años de edad, fue evaluada",
                "en el día de la fecha y presenta:", "• Hipertensión arterial no controlada (170/105 mmHg).",
                "Por lo expuesto, NO se encuentra APTA para realizar actividad física en gimnasio hasta",
                "La Plata, 20 de octubre de 2026.", "DR. RAMIRO ETCHEVERRY", "M.P. 48.213"));
        assertThat(d.pacienteNombre()).isEqualTo("Daniela Cardozo");
        assertThat(d.pacienteDni()).isEqualTo("30498979");
        assertThat(d.apto()).isFalse();
        assertThat(d.fechaIso()).isEqualTo("2026-10-20");
        assertThat(d.medicoNombre()).isEqualTo("Dr. Ramiro Etcheverry");
        assertThat(d.patologias()).containsExactly("Hipertensión arterial no controlada (170/105 mmHg)");
    }

    @Test
    void leeUnaListaDeDiagnosticosConYSinVinetas() {
        assertThat(ParserCertificado.leer(renglones(
                "Certifico que la Sra. Agustina Ríos, DNI 47.449.269, de 53 años de edad, se encuentra bajo",
                "mi control médico y presenta el siguiente diagnóstico:", "• Esguince de tobillo derecho en rehabilitación.",
                "Se encuentra APTA para realizar actividad física en gimnasio, con las siguientes")).patologias())
                .containsExactly("Esguince de tobillo derecho en rehabilitación");
        assertThat(ParserCertificado.leer(renglones("Antecedentes / patologías:", "Escoliosis dorsolumbar leve.",
                "Lumbalgia mecánica crónica.", "Restricciones / indicaciones:", "Evitar cargas axiales elevadas.")).patologias())
                .containsExactly("Escoliosis dorsolumbar leve", "Lumbalgia mecánica crónica");
    }

    @Test
    void elTituloNoDiceSiEstaApto() {
        assertThat(ParserCertificado.leer(renglones("CONSTANCIA DE APTO FÍSICO", "Paciente: Juan Pérez")).apto()).isNull();
    }

    @Test
    void toleraErroresTipicosDelOcr() {
        ParserCertificado.DatosLeidos d = ParserCertificado.leer(renglones(
                "Certifico que Federico Molina, DN1 39.846.594,", "se encuentra apto para realizar actividad",
                "Mendoza, 6 de septiambre de 2026"));
        assertThat(d.pacienteNombre()).isEqualTo("Federico Molina");
        assertThat(d.pacienteDni()).isEqualTo("39846594");
        assertThat(d.fechaIso()).isEqualTo("2026-09-06");
    }

    @Test
    void noUsaLaFechaDeNacimiento() {
        assertThat(ParserCertificado.leer(renglones("Fecha de nacimiento: 02/06/1977", "Neuquén, 13/04/2026")).fechaIso())
                .isEqualTo("2026-04-13");
    }

    @Test
    void ignoraLosRenglonesDudosos() {
        List<LineaOcr> lineas = List.of(new LineaOcr("DNI 30.111.222", 0.6, 0, 0, 0, 0));
        assertThat(ParserCertificado.leer(lineas).pacienteDni()).isNull();
    }

    @Test
    void convierteFechasArgentinas() {
        assertThat(ParserCertificado.fechaIso("6/10/2026")).isEqualTo("2026-10-06");
        assertThat(ParserCertificado.fechaIso("06-10-26")).isEqualTo("2026-10-06");
        assertThat(ParserCertificado.fechaIso("6 de octubre de 2026")).isEqualTo("2026-10-06");
        assertThat(ParserCertificado.fechaIso("31/02/2027")).isEqualTo("2027-02-31");   // imposible: la valida otro
        assertThat(ParserCertificado.fechaIso("octubre")).isNull();
    }
}
