package com.summit.backend.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * La demostración de un ejercicio puede ser un GIF, una imagen o un video corto (WebM o MP4): se reconoce por el
 * contenido, no por la extensión, y al servirlo vuelve con el tipo correcto para que el navegador lo reproduzca.
 */
class ArchivoMediaEjercicioTest {

    @TempDir
    Path carpeta;

    private static byte[] webm() {
        byte[] c = new byte[48];
        c[0] = 0x1A; c[1] = 0x45; c[2] = (byte) 0xDF; c[3] = (byte) 0xA3;
        byte[] tipo = "webm".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(tipo, 0, c, 24, tipo.length);
        return c;
    }

    @Test
    void aceptaVideosWebmYMp4YLosSirveConSuTipo() throws Exception {
        ArchivoService archivos = new ArchivoService(carpeta.toString());

        String rutaWebm = archivos.guardarImagenOGif(new MockMultipartFile("archivo", "x.bin", "application/octet-stream", webm()),
                "ejercicios", "media");
        assertThat(rutaWebm).endsWith(".webm");
        assertThat(archivos.cargar(rutaWebm).tipo()).isEqualTo("video/webm");

        byte[] mp4 = new byte[32];
        System.arraycopy("ftypisom".getBytes(StandardCharsets.US_ASCII), 0, mp4, 4, 8);
        String rutaMp4 = archivos.guardarImagenOGif(new MockMultipartFile("archivo", "x.webm", "video/webm", mp4),
                "ejercicios", "media");
        assertThat(rutaMp4).endsWith(".mp4");
        assertThat(archivos.cargar(rutaMp4).tipo()).isEqualTo("video/mp4");
    }

    @Test
    void unArchivoQueSoloSeLlamaWebmNoPasa() throws Exception {
        ArchivoService archivos = new ArchivoService(carpeta.toString());
        byte[] texto = "esto no es un video".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> archivos.guardarImagenOGif(new MockMultipartFile("archivo", "truco.webm", "video/webm", texto),
                "ejercicios", "media"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Formato no permitido");
        // Los certificados siguen aceptando solo PDF o imagen
        assertThatThrownBy(() -> archivos.guardar(new MockMultipartFile("archivo", "apto.webm", "video/webm", webm()),
                "certificados", "socio"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
