package com.summit.backend.service.ocr;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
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

    // Los casos de abajo salen del set sintético de 50 certificados del 16/12 (reposo, constancias, recetarios)

    // Desde el 17/12/2026 un reposo cuenta como apto (es por unos días): se avisa hasta cuándo
    @Test
    void unReposoEsAptoYSeSabeHastaCuando() {
        List<LineaOcr> lineas = renglones(
                "Certifico haber asistido en el día de la fecha a el Sr. FEDERICO PÉREZ",
                "(DNI 41.467.381), de 25 años, quien presenta faringitis aguda. Se indica reposo",
                "laboral por 3 (tres) días a partir del 30/07/2025, debiendo evitar esfuerzos físicos y",
                "Plottier, 30/07/2025", "MÉDICA DE FAMILIA", "M.P. N.° 2026");
        ParserCertificado.DatosLeidos d = ParserCertificado.leer(lineas);
        assertThat(d.apto()).isTrue();
        assertThat(d.pacienteNombre()).isEqualTo("FEDERICO PÉREZ");
        assertThat(d.pacienteDni()).isEqualTo("41467381");
        // 3 días a partir del 30/07: el 30, el 31 y el 1/08; vuelve el 2/08
        assertThat(ParserCertificado.reposo(lineas, d.fechaIso()))
                .isEqualTo(new ParserCertificado.Reposo(3, LocalDate.of(2025, 7, 30), LocalDate.of(2025, 8, 2)));
        // "a partir de la fecha": desde la de emisión
        assertThat(ParserCertificado.reposo(renglones("Indico reposo escolar de 5 (cinco) días a partir de la fecha."), "2026-03-05"))
                .isEqualTo(new ParserCertificado.Reposo(5, LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 10)));
        assertThat(ParserCertificado.reposo("Reposo por 48 horas.", "2026-03-05").dias()).isEqualTo(2);
        assertThat(ParserCertificado.reposo("Se indica reposo deportivo por dos semanas.", "2026-03-05").dias()).isEqualTo(14);
        assertThat(ParserCertificado.reposo("Indico reposo laboral hasta el 09/03/2026 inclusive.", "2026-03-05"))
                .isEqualTo(new ParserCertificado.Reposo(5, LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 10)));
        // Reposo sin cuántos días: se sabe que hay reposo, no hasta cuándo
        assertThat(ParserCertificado.reposo("Se indica reposo relativo.", "2026-03-05"))
                .isEqualTo(new ParserCertificado.Reposo(null, null, null));
        assertThat(ParserCertificado.leer(renglones("Indico reposo escolar de 5 (cinco) días a partir de la fecha.")).apto()).isTrue();
        assertThat(ParserCertificado.leer(renglones("Se indica reposo deportivo por 7 días; luego se encuentra apto.")).apto()).isTrue();
        // Un NO APTO escrito sigue siendo no apto, aunque también indique reposo
        assertThat(ParserCertificado.leer(renglones("NO APTO para actividad física. Reposo absoluto por 10 días.")).apto()).isFalse();
        // "FC en reposo" no es un reposo indicado
        assertThat(ParserCertificado.leer(renglones("FC en reposo: 70 lpm. Se encuentra APTO.")).apto()).isTrue();
        assertThat(ParserCertificado.reposo("FC en reposo: 70 lpm. Se encuentra APTO.", "2026-03-05")).isNull();
    }

    @Test
    void unAptoSinLaPalabraApto() {
        assertThat(ParserCertificado.leer(renglones("ha sido examinada en el día de la fecha, no presentando signos ni",
                "síntomas de patologías que contraindiquen su participación en las clases de Educación Física.")).apto()).isTrue();
        assertThat(ParserCertificado.leer(renglones("No se constatan patologías que contraindiquen tareas administrativas.")).apto())
                .isTrue();
        // Sin la negación no es un apto
        assertThat(ParserCertificado.leer(renglones("Presenta una patología que contraindica la actividad.")).apto()).isNull();
    }

    @Test
    void leeElPacienteEscritoDeOtrasFormas() {
        assertThat(ParserCertificado.leer(renglones("Por medio del presente certifico haber examinado a el menor",
                "Tomás Iván Zabala (DNI N.° 56.496.749), de 6 años de edad,")).pacienteNombre()).isEqualTo("Tomás Iván Zabala");
        assertThat(ParserCertificado.leer(renglones("Sra. RAMÍREZ, Mariana Inés (DNI N.° 33584085), de 38 años"))
                .pacienteNombre()).isEqualTo("Mariana Inés Ramírez");
        assertThat(ParserCertificado.leer(renglones("Certifico que la Sra. MORALES, Sofía Inés, DNI N.°", "38.518.952, 29 años"))
                .pacienteNombre()).isEqualTo("Sofía Inés Morales");
        assertThat(ParserCertificado.leer(renglones("Paciente: FERRARO, Mariana", "DNI: 52856147")).pacienteNombre())
                .isEqualTo("Mariana Ferraro");
    }

    // Lote de 100 del 17/12: iniciales, el título mal leído por el OCR y el nombre más completo
    @Test
    void reconoceUnaConstanciaQueNoHablaDeAptitud() {
        List<LineaOcr> constancia = renglones("CONSTANCIA", "Dejo constancia de que el Sr. ROSSI, Lautaro (DNI 37.476.462), de 29 años, es",
                "paciente de este consultorio y se encuentra en seguimiento por hipotiroidismo primario desde",
                "el año 2021, actualmente en tratamiento con levotiroxina 100 mcg por día.");
        assertThat(ParserCertificado.leer(constancia).apto()).isNull();
        assertThat(ParserCertificado.noHablaDeAptitud(constancia)).isTrue();
        assertThat(ParserCertificado.leer(constancia).pacienteNombre()).isEqualTo("Lautaro Rossi");
        assertThat(ParserCertificado.noHablaDeAptitud(renglones("Dejo constancia de que está en tratamiento y se encuentra apto")))
                .isFalse();
        assertThat(ParserCertificado.noHablaDeAptitud(renglones("Certifico que el Sr. Juan Pérez se encuentra bien"))).isFalse();
        assertThat(ParserCertificado.indicaReposo(renglones("Se indica reposo laboral por 4 días"))).isTrue();
    }

    @Test
    void elDengueSinSignosDeAlarmaEsUnaPatologia() {
        assertThat(ParserCertificado.leer(renglones("Valentina López (DNI N.° 58.487.122), de 6 años, quien",
                "presenta dengue sin signos de alarma. Se indica reposo")).patologias()).containsExactly("dengue sin signos de alarma");
        assertThat(ParserCertificado.leer(renglones("N° 40.682.631 presenta cuadro de dengue sin",
                "signos de alarma - CIE-1o Ago. Indico reposo laboral")).patologias()).containsExactly("dengue sin signos de alarma");
        // Lo que empieza con "signos" o "síntomas" sigue sin ser una patología
        assertThat(ParserCertificado.leer(renglones("El paciente presenta signos vitales normales.")).patologias()).isEmpty();
    }

    @Test
    void encuentraLaPatologiaEnMedioDeLaOracion() {
        assertThat(ParserCertificado.leer(renglones("fue asistido en consulta en el día de la fecha presentando un cuadro compatible",
                "con lumbalgia aguda. Por tal motivo, se indica reposo laboral")).patologias()).containsExactly("lumbalgia aguda");
        assertThat(ParserCertificado.leer(renglones("DNI N° 32.725.975presenta cuadro de S93.4 – esguince",
                "de tobillo derecho grado I-II. Indico reposo laboral")).patologias()).containsExactly("esguince de tobillo derecho grado I-II");
        assertThat(ParserCertificado.leer(renglones("se encuentra bajo mi control por asma bronquial leve persistente, en tratamiento"))
                .patologias()).containsExactly("asma bronquial leve persistente");
        assertThat(ParserCertificado.leer(renglones("padece gonartrosis bilateral - M17.0, actualmente controlada")).patologias())
                .containsExactly("gonartrosis bilateral");
        // Solo el código: mejor el código que nada
        assertThat(ParserCertificado.leer(renglones("quien presenta Dx J02.9. (CIE-10). Se indica reposo")).patologias())
                .containsExactly("CIE-10 J02.9");
        // No son patologías
        assertThat(ParserCertificado.leer(renglones("Antecedentes patológicos: Norefiere")).patologias()).isEmpty();
        assertThat(ParserCertificado.leer(renglones("Presenta buena adherencia al tratamiento y control adecuado",
                "quien al examen clínico no. presenta signos ni síntomas de enfermedad")).patologias()).isEmpty();
    }

    @Test
    void encuentraLasIndicaciones() {
        assertThat(ParserCertificado.indicaciones(renglones("se indica reposo laboral por 4 días, debiendo evitar la carga de peso,",
                "la flexión de tronco y la permanencia prolongada en posición sentada, con control evolutivo en 5 días.")))
                .containsExactly("Evitar la carga de peso, la flexión de tronco y la permanencia prolongada en posición sentada");
        assertThat(ParserCertificado.indicaciones(renglones("debiendo respetar las siguientes recomendaciones: evitar ejercicios",
                "isométricos de alta intensidad, controlar la tensión arterial en forma periódica y mantener dieta hiposódica.")))
                .containsExactly("Evitar ejercicios isométricos de alta intensidad",
                        "Controlar la tensión arterial en forma periódica y mantener dieta hiposódica");
        assertThat(ParserCertificado.indicaciones(renglones("Evitar mojarse los oídos y la exposición al viento. Control en 4 días.")))
                .containsExactly("Evitar mojarse los oídos y la exposición al viento");
        assertThat(ParserCertificado.indicaciones(renglones("Se encuentra APTO para la actividad física."))).isEmpty();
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
