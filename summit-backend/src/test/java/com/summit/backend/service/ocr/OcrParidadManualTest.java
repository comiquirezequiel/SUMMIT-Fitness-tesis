package com.summit.backend.service.ocr;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.awt.image.BufferedImage;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Herramienta de medición (no corre con los tests de siempre): pasa un set de aptos de prueba por el OCR y el
 * parser en Java y guarda el resultado con el formato de las mediciones de la tesis (comparacion-ia), para
 * comparar contra la versión en Python.
 *
 * <p>Uso: variables de entorno OCR_CARPETA (carpeta de aptos), OCR_VERDAD (verdad.json) y OCR_SALIDA, y {@code ./mvnw test -Dtest=OcrParidadManualTest}
 * </p>
 */
@EnabledIfEnvironmentVariable(named = "OCR_CARPETA", matches = ".+")
class OcrParidadManualTest {

    @Test
    void medirSet() throws Exception {
        ObjectMapper mapper = JsonMapper.builder().build();
        Path carpeta = Path.of(System.getenv("OCR_CARPETA"));
        JsonNode verdad = mapper.readTree(Files.readString(Path.of(System.getenv("OCR_VERDAD")), StandardCharsets.UTF_8));
        Path salida = Path.of(System.getenv("OCR_SALIDA"));
        Files.createDirectories(salida);
        MotorOcr motor = new MotorOcr(true);
        motor.leer(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB));   // carga los modelos antes de medir
        try (BufferedWriter resultados = Files.newBufferedWriter(salida.resolve("resultados.jsonl"), StandardCharsets.UTF_8);
             BufferedWriter lineasArchivo = Files.newBufferedWriter(salida.resolve("lineas.jsonl"), StandardCharsets.UTF_8)) {
            for (JsonNode v : verdad) {
                byte[] contenido = Files.readAllBytes(carpeta.resolve(v.path("archivo").asText()));
                long inicio = System.nanoTime();
                List<LineaOcr> lineas = new ArrayList<>();
                String fuente;
                if (v.path("archivo").asText().toLowerCase().endsWith(".pdf")) {
                    try (PDDocument pdf = Loader.loadPDF(contenido)) {
                        PDFTextStripper extractor = new PDFTextStripper();
                        extractor.setEndPage(3);
                        String texto = extractor.getText(pdf).strip();
                        if (texto.replaceAll("\\s+", "").length() >= 40) {
                            texto.lines().filter(l -> !l.isBlank()).forEach(l -> lineas.add(LineaOcr.deTexto(l)));
                            fuente = "TEXTO_PDF";
                        } else {
                            PDFRenderer render = new PDFRenderer(pdf);
                            for (int i = 0; i < Math.min(2, pdf.getNumberOfPages()); i++) {
                                BufferedImage pagina = render.renderImageWithDPI(i, 150);
                                lineas.addAll(Casillas.marcar(pagina, motor.leer(pagina)));
                            }
                            fuente = "PDF_ESCANEADO";
                        }
                    }
                } else {
                    BufferedImage imagen = MotorOcr.achicar(MotorOcr.decodificar(contenido), 1600);
                    lineas.addAll(Casillas.marcar(imagen, motor.leer(imagen)));
                    fuente = "IMAGEN";
                }
                ParserCertificado.DatosLeidos d = ParserCertificado.leer(lineas);
                double segundos = (System.nanoTime() - inicio) / 1e9;
                Map<String, Object> respuesta = new LinkedHashMap<>();
                respuesta.put("pacienteNombre", d.pacienteNombre());
                respuesta.put("pacienteDni", d.pacienteDni());
                respuesta.put("medicoNombre", d.medicoNombre());
                respuesta.put("medicoMatricula", d.medicoMatricula());
                respuesta.put("apto", d.apto());
                respuesta.put("fechaEmision", d.fechaIso());
                respuesta.put("patologias", d.patologias());
                respuesta.put("fuente", fuente);
                Map<String, Object> fila = new LinkedHashMap<>();
                fila.put("archivo", v.path("archivo").asText());
                fila.put("numero", v.path("numero").asInt());
                fila.put("http", 200);
                fila.put("segundos", Math.round(segundos * 10) / 10.0);
                fila.put("respuesta", respuesta);
                resultados.write(mapper.writeValueAsString(fila));
                resultados.newLine();
                List<List<Object>> crudas = new ArrayList<>();
                lineas.forEach(l -> crudas.add(List.of(l.texto(), Math.round(l.confianza() * 1000) / 1000.0)));
                lineasArchivo.write(mapper.writeValueAsString(Map.of("archivo", v.path("archivo").asText(),
                        "numero", v.path("numero").asInt(), "fuente", fuente, "segundos_ocr", Math.round(segundos * 100) / 100.0,
                        "lineas", crudas)));
                lineasArchivo.newLine();
            }
        }
    }
}
