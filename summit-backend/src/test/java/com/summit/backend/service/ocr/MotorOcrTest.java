package com.summit.backend.service.ocr;

import org.junit.jupiter.api.Test;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El OCR (modelos ONNX) y la detección de casillas, con imágenes dibujadas en el test: no dependen de archivos
 * externos ni de Ollama.
 */
class MotorOcrTest {

    private static BufferedImage hoja(int ancho, int alto) {
        BufferedImage img = new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, ancho, alto);
        g.dispose();
        return img;
    }

    @Test
    void leeUnRenglonImpreso() {
        BufferedImage img = hoja(900, 160);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 40));
        g.drawString("Certifico que Juan Pérez, DNI 30.111.222", 30, 95);
        g.dispose();

        List<LineaOcr> lineas = new MotorOcr(true).leer(img);

        String texto = String.join(" ", lineas.stream().map(LineaOcr::texto).toList());
        assertThat(texto).contains("30.111.222").contains("Juan");
        assertThat(lineas).allSatisfy(l -> assertThat(l.confianza()).isGreaterThan(0.5));
    }

    @Test
    void deshabilitadoNoCarga() {
        MotorOcr motor = new MotorOcr(false);
        assertThat(motor.disponible()).isFalse();
        assertThat(motor.motivo()).contains("deshabilitado");
    }

    @Test
    void marcaLaCasillaQueTieneLaX() {
        BufferedImage img = hoja(800, 200);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke(2));
        g.drawRect(40, 40, 30, 30);    // casilla de "SE ENCUENTRA APTO", con la X
        g.drawLine(44, 44, 66, 66);
        g.drawLine(66, 44, 44, 66);
        g.drawRect(40, 120, 30, 30);   // casilla de "NO SE ENCUENTRA APTO", vacía
        g.dispose();
        List<LineaOcr> lineas = List.of(
                new LineaOcr("SE ENCUENTRA APTO/A para realizar actividad física", 0.99, 80, 40, 700, 70),
                new LineaOcr("NO SE ENCUENTRA APTO/A para realizar actividad física", 0.99, 80, 120, 700, 150));

        List<LineaOcr> marcadas = Casillas.marcar(img, lineas);

        assertThat(marcadas.get(0).texto()).startsWith("[X] ");
        assertThat(marcadas.get(1).texto()).doesNotStartWith("[X]");
        assertThat(ParserCertificado.leer(marcadas).apto()).isTrue();
    }

    @Test
    void sinMarcaNoMarcaNinguna() {
        BufferedImage img = hoja(800, 200);
        List<LineaOcr> lineas = List.of(
                new LineaOcr("SE ENCUENTRA APTO/A", 0.99, 80, 40, 700, 70),
                new LineaOcr("NO SE ENCUENTRA APTO/A", 0.99, 80, 120, 700, 150));
        assertThat(Casillas.marcar(img, lineas)).isEqualTo(lineas);
    }
}
