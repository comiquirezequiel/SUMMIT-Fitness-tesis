package com.summit.backend.service.ocr;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Casillas marcadas en formularios APTO / NO APTO, mirando la imagen: el OCR no lee la "X" como texto.
 *
 * <p>Para cada renglón que es una opción ("SE ENCUENTRA APTO/A...", "NO SE ENCUENTRA APTO/A...") se mide qué
 * proporción de píxeles oscuros hay dentro del cuadrado que está a su izquierda (sin el borde impreso). La opción
 * con bastante más tinta que las otras es la marcada y su texto pasa a empezar con "[X] ". Si ninguna se destaca
 * (sin marca o con las dos marcadas), no se decide nada.</p>
 */
public final class Casillas {

    private static final Pattern OPCION = Pattern.compile("\\bapt[oa]", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern TITULO = Pattern.compile("\\b(?:constancia|certificado)\\s+(?:medico\\s+)?de\\s+apt",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final double TINTA_MINIMA = 0.08;   // proporción de píxeles oscuros para considerar una marca
    private static final double VENTAJA = 2.5;         // la marcada tiene que tener 2,5 veces la tinta de la segunda

    private Casillas() {
    }

    public static List<LineaOcr> marcar(BufferedImage imagen, List<LineaOcr> lineas) {
        List<Integer> opciones = new ArrayList<>();
        for (int i = 0; i < lineas.size(); i++) {
            String t = ParserCertificado.sinTildes(lineas.get(i).texto()).toLowerCase();
            if (OPCION.matcher(t).find() && !TITULO.matcher(t).find()) {
                opciones.add(i);
            }
        }
        if (opciones.size() < 2) {
            return lineas;
        }
        int[][] gris = gris(imagen);
        // "Oscuro" es relativo al papel: la mediana de la página menos 60 (una foto con poca luz es más gris)
        double umbral = Math.min(160, mediana(gris) - 60);
        List<double[]> tintas = new ArrayList<>();   // {tinta, índice}
        for (int i : opciones) {
            tintas.add(new double[]{tinta(gris, lineas.get(i), umbral), i});
        }
        tintas.sort(Comparator.comparingDouble((double[] t) -> t[0]).reversed());
        double mayor = tintas.get(0)[0], segunda = tintas.get(1)[0];
        if (mayor < TINTA_MINIMA || mayor < VENTAJA * Math.max(segunda, 0.01)) {
            return lineas;
        }
        List<LineaOcr> resultado = new ArrayList<>(lineas);
        int elegida = (int) tintas.get(0)[1];
        resultado.set(elegida, lineas.get(elegida).conTexto("[X] " + lineas.get(elegida).texto()));
        return resultado;
    }

    // La casilla: un cuadrado de ~1 alto de renglón, pegado a la izquierda del texto; solo su interior
    // (se descarta el 25 % de cada lado, donde está el borde impreso).
    private static double tinta(int[][] gris, LineaOcr linea, double umbral) {
        double alto = linea.yMax() - linea.yMin();
        if (alto < 6) {
            return 0;
        }
        int izq = Math.max(0, (int) (linea.xMin() - 1.9 * alto)), der = Math.max(0, (int) (linea.xMin() - 0.15 * alto));
        int arr = Math.max(0, (int) (linea.yMin() - 0.15 * alto)), aba = Math.max(0, (int) (linea.yMax() + 0.15 * alto));
        der = Math.min(der, gris[0].length);
        aba = Math.min(aba, gris.length);
        int h = aba - arr, w = der - izq;
        if (h <= 0 || w <= 0) {
            return 0;
        }
        int y0 = arr + (int) (h * 0.25), y1 = arr + (int) (h * 0.75), x0 = izq + (int) (w * 0.25), x1 = izq + (int) (w * 0.75);
        int total = 0, oscuros = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                total++;
                if (gris[y][x] < umbral) {
                    oscuros++;
                }
            }
        }
        return total == 0 ? 0 : (double) oscuros / total;
    }

    // Escala de grises con los mismos pesos que usa la librería de imágenes de Python (ITU-R 601).
    private static int[][] gris(BufferedImage imagen) {
        int[][] g = new int[imagen.getHeight()][imagen.getWidth()];
        for (int y = 0; y < imagen.getHeight(); y++) {
            for (int x = 0; x < imagen.getWidth(); x++) {
                int rgb = imagen.getRGB(x, y);
                g[y][x] = (((rgb >> 16) & 0xFF) * 299 + ((rgb >> 8) & 0xFF) * 587 + (rgb & 0xFF) * 114) / 1000;
            }
        }
        return g;
    }

    private static double mediana(int[][] gris) {
        long[] histograma = new long[256];
        long total = 0;
        for (int[] fila : gris) {
            for (int v : fila) {
                histograma[v]++;
                total++;
            }
        }
        long acumulado = 0;
        for (int v = 0; v < 256; v++) {
            acumulado += histograma[v];
            if (acumulado * 2 >= total) {
                return v;
            }
        }
        return 255;
    }
}
