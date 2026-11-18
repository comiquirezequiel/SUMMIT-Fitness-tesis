package com.summit.backend.service;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Antes de abrir un certificado se mira el tamaño que declara: un archivo de pocos bytes puede declarar una imagen
 * enorme y dejar al backend sin memoria (auditoría integral, S-03). No levanta la aplicación.
 */
class TamanoCertificadoTest {

    // El comienzo de un PNG (firma + bloque IHDR) que declara ese ancho y alto, sin ningún píxel
    private static byte[] encabezadoPng(int ancho, int alto) {
        byte[] ihdr = ByteBuffer.allocate(17).put("IHDR".getBytes(StandardCharsets.US_ASCII))
                .putInt(ancho).putInt(alto).put(new byte[]{8, 2, 0, 0, 0}).array();
        CRC32 crc = new CRC32();
        crc.update(ihdr);
        return ByteBuffer.allocate(8 + 4 + 17 + 4)
                .put(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})
                .putInt(13).put(ihdr).putInt((int) crc.getValue()).array();
    }

    // El comienzo de un WEBP extendido (VP8X) que declara ese ancho y alto
    private static byte[] encabezadoWebp(int ancho, int alto) {
        byte[] c = new byte[30];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, c, 0, 4);
        System.arraycopy("WEBPVP8X".getBytes(StandardCharsets.US_ASCII), 0, c, 8, 8);
        c[16] = 10;
        int a = ancho - 1, h = alto - 1;
        c[24] = (byte) a; c[25] = (byte) (a >> 8); c[26] = (byte) (a >> 16);
        c[27] = (byte) h; c[28] = (byte) (h >> 8); c[29] = (byte) (h >> 16);
        return c;
    }

    private static byte[] imagen(String formato, int ancho, int alto) throws IOException {
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB), formato, salida);
        return salida.toByteArray();
    }

    @Test
    void unaFotoComunPasa() throws IOException {
        assertThat(AsistenteIaService.pixelesDeclarados(imagen("png", 400, 300), "image/png")).isEqualTo(120_000);
        assertThat(AsistenteIaService.pixelesDeclarados(imagen("jpg", 400, 300), "image/jpeg")).isEqualTo(120_000);
        assertThatCode(() -> AsistenteIaService.controlarTamanoImagen(imagen("jpg", 400, 300), "image/jpeg"))
                .doesNotThrowAnyException();
        // Una foto de 48 megapíxeles (8000 x 6000) es de un celular: entra
        assertThatCode(() -> AsistenteIaService.controlarTamanoImagen(encabezadoPng(8000, 6000), "image/png"))
                .doesNotThrowAnyException();
    }

    @Test
    void unPngDePocosBytesQueDeclaraUnaImagenEnormeSeRechazaSinAbrirlo() {
        byte[] bomba = encabezadoPng(20_000, 20_000);
        assertThat(bomba.length).isLessThan(100);
        assertThat(AsistenteIaService.pixelesDeclarados(bomba, "image/png")).isEqualTo(400_000_000L);
        assertThatThrownBy(() -> AsistenteIaService.controlarTamanoImagen(bomba, "image/png"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("demasiado grande");
    }

    @Test
    void elTamanoDeUnWebpSaleDeSuEncabezado() {
        assertThat(AsistenteIaService.pixelesDeclarados(encabezadoWebp(1200, 1600), "image/webp")).isEqualTo(1_920_000);
        assertThatThrownBy(() -> AsistenteIaService.controlarTamanoImagen(encabezadoWebp(16_000, 16_000), "image/webp"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("demasiado grande");
    }

    @Test
    void siNoSePuedeSaberElTamanoNoSeAbre() {
        byte[] roto = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 0, 0};
        assertThatThrownBy(() -> AsistenteIaService.controlarTamanoImagen(roto, "image/jpeg"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("No se pudo leer");
        assertThatThrownBy(() -> AsistenteIaService.controlarTamanoImagen(new byte[30], "image/webp"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unaHojaComunSeDibujaA150DpiYUnaGiganteConMenos() {
        // A4: 595 x 842 puntos
        assertThat(AsistenteIaService.dpiParaHoja(595, 842)).isEqualTo(150f);
        // 200 x 200 pulgadas (lo máximo que admite un PDF): a 150 dpi serían 900 millones de píxeles
        float dpi = AsistenteIaService.dpiParaHoja(14_400, 14_400);
        assertThat(dpi).isLessThan(150f);
        double pixeles = (200.0 * dpi) * (200.0 * dpi);
        assertThat(pixeles).isLessThanOrEqualTo(AsistenteIaService.PIXELES_MAXIMOS_PAGINA * 1.01);
        // Una hoja sin medidas no rompe la cuenta
        assertThat(AsistenteIaService.dpiParaHoja(0, 0)).isEqualTo(150f);
    }
}
