package com.summit.backend.dto;

// Lombok genera el código repetitivo en tiempo de compilación:
// @Data → getters, setters, equals, hashCode y toString; @Builder → construcción campo por campo
// (AnalisisCertificadoDTO.builder().apto(true)...build()); @NoArgsConstructor/@AllArgsConstructor → constructores.
import lombok.Builder;

import java.time.LocalDate;
import java.util.List;

/**
 * Lo que el asistente de IA leyó en un certificado médico. Es una propuesta: el personal la revisa
 * antes de guardarla en la ficha del socio.
 *
 * <p><b>Qué es un DTO:</b> "Data Transfer Object", un objeto que solo transporta datos entre el backend y el
 * frontend. Spring lo convierte automáticamente a JSON. Se usa en lugar de devolver entidades de la base
 * para controlar exactamente qué datos salen y con qué nombres.</p>
 *
 * <p>Lo arma AsistenteIaService.analizar(...) y lo muestra el componente ResultadoAnalisis del frontend.</p>
 *
 * <p><b>Lectura en dos etapas:</b> el pedido responde enseguida y la lectura se completa en segundo plano. El
 * frontend la vuelve a pedir (GET /api/ia/lecturas/{idLectura}) hasta que {@code estado} es COMPLETA o ERROR:</p>
 * <ul>
 *   <li>PARCIAL: el OCR ya leyó los datos críticos (paciente, DNI, matrícula, fecha y apto); faltan el médico,
 *       las patologías y las indicaciones, que completa un modelo de texto.</li>
 *   <li>LEYENDO: el OCR no alcanzó (letra a mano, foto mala): el modelo con visión está leyendo todo.</li>
 *   <li>COMPLETA: la lectura terminó. ERROR: no se pudo leer ({@code error} dice por qué).</li>
 * </ul>
 */
@Builder(toBuilder = true)   // toBuilder: copia de la lectura parcial con los datos que faltaban
public record AnalisisCertificadoDTO(
        String idLectura, // para pedir cómo sigue la lectura
        String estado, // PARCIAL, LEYENDO, COMPLETA o ERROR
        String error, // por qué no se pudo leer (solo con estado ERROR)
        String pacienteNombre, // a quién se le hizo el certificado (según lo que se lee)
        String pacienteDni, // solo números; null si no figura
        String medicoNombre, // quién firma el certificado (según lo que se lee); null si no figura
        String medicoMatricula, // matrícula tal como figura (ej. "M.N. 98.765"); null si no figura
        // Reglas exactas que calcula el backend: otro DNI, no apto, vencido, fecha ilegible/imposible/futura,
        // matrícula ausente o sin número. Revisar antes de guardar.
        List<String> advertencias,
        // El certificado se lee mal (foto o escaneo de baja calidad): conviene dejarlo pendiente para que lo revise un
        // profesor. En la auditoría clínica, todas las lecturas equivocadas de los 50 aptos de prueba tenían esta marca.
        boolean revisionRecomendada,
        // Indicios de certificado falso o no válido que detectó la IA (ej. "admite que no hubo examen"). Es una
        // opinión del modelo, no una regla exacta: por eso viaja separado de las advertencias.
        List<String> senalesDeAlerta,
        Boolean apto, // null si el certificado no lo dice (Boolean y no boolean: admite null)
        LocalDate fechaEmision, // null si no figura o no se pudo leer (viaja como "AAAA-MM-DD")
        List<String> patologias, // condiciones mencionadas, en pocas palabras
        List<String> etiquetas, // zonas del catálogo afectadas (HOMBRO, RODILLA...): alimentan la regla firme
        List<String> restricciones, // lo que el médico indica evitar o cuidar
        String resumen, // para el profesor
        String observacionesSugeridas, // texto listo para el campo de patologías del certificado
        String fuente, // TEXTO_PDF, PDF_ESCANEADO o IMAGEN (cómo se leyó el archivo)
        String modelo, // qué hizo la lectura (trazabilidad), ej. "OCR + qwen2.5:1.5b" o "qwen3-vl:2b-instruct"
        double segundos) { // cuánto tardó (se muestra al usuario)
}
