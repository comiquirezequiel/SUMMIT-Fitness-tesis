package com.summit.backend.config;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Los ejercicios visibles del catálogo base traen su demostración como video del frontend (/ejercicios/x.webm, con la
 * miniatura x.jpg al lado). Si alguien agrega un ejercicio al CSV sin su video, o borra un archivo, este test lo avisa
 * antes de que el catálogo muestre recuadros vacíos.
 */
class CatalogoVideosTest {

    private static final Path PUBLICO = Path.of("..", "summit-frontend", "public");

    @Test
    void cadaVideoDelCatalogoTieneSuArchivoYSuMiniatura() throws Exception {
        List<String> faltan = new ArrayList<>();
        int videos = 0;
        try (InputStream in = CatalogoVideosTest.class.getResourceAsStream("/ejercicios_catalogo.csv")) {
            assertThat(in).isNotNull();
            String[] lineas = new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R");
            for (int i = 1; i < lineas.length; i++) {
                int desde = lineas[i].indexOf(",/ejercicios/");
                if (desde < 0) {
                    continue;
                }
                String url = lineas[i].substring(desde + 1, lineas[i].indexOf(',', desde + 1));
                videos++;
                for (String archivo : List.of(url, url.replaceFirst("\\.webm$", ".jpg"))) {
                    if (!Files.isRegularFile(PUBLICO.resolve(archivo.substring(1)))) {
                        faltan.add(archivo);
                    }
                }
            }
        }
        assertThat(videos).as("ejercicios con video local").isGreaterThan(100);
        assertThat(faltan).as("archivos que faltan en summit-frontend/public").isEmpty();
    }

    @Test
    void elCatalogoSoloReemplazaSuPropiaDemostracion() {
        assertThat(DataSeeder.esMediaDelCatalogo(null)).isTrue();
        assertThat(DataSeeder.esMediaDelCatalogo("https://fitcron.com/wp-content/uploads/x_720.gif")).isTrue();
        assertThat(DataSeeder.esMediaDelCatalogo("/ejercicios/dominadas.webm")).isTrue();
        assertThat(DataSeeder.esMediaDelCatalogo("/gym-exercises/dominadas.gif")).isTrue();
        // Lo que subió o pegó el gimnasio no se toca
        assertThat(DataSeeder.esMediaDelCatalogo("/api/ejercicios/media/media-1.webm")).isFalse();
        assertThat(DataSeeder.esMediaDelCatalogo("https://youtube.com/otro.gif")).isFalse();
    }
}
