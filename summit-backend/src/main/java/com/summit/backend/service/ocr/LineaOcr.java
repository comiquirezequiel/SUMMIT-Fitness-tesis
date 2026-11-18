package com.summit.backend.service.ocr;

/**
 * Un renglón que leyó el OCR: el texto, qué tan seguro está (0 a 1) y el rectángulo que ocupa en la imagen.
 *
 * <p>La posición se usa para mirar la casilla que está a la izquierda de un renglón (Casillas). Un PDF con texto
 * no tiene imagen: sus renglones van con confianza 1 y posición 0.</p>
 */
public record LineaOcr(String texto, double confianza, double xMin, double yMin, double xMax, double yMax) {

    /** Un renglón de texto que no salió de una imagen (PDF con texto): confianza total y sin posición. */
    public static LineaOcr deTexto(String texto) {
        return new LineaOcr(texto, 1.0, 0, 0, 0, 0);
    }

    /** El mismo renglón con otro texto (por ejemplo, con "[X] " delante si su casilla está marcada). */
    public LineaOcr conTexto(String nuevo) {
        return new LineaOcr(nuevo, confianza, xMin, yMin, xMax, yMax);
    }
}
