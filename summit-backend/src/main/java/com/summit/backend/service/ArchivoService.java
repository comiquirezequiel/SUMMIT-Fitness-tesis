package com.summit.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Guarda y entrega los archivos subidos (certificados médicos, comprobantes).
 * Los archivos quedan fuera del repositorio, en la carpeta summit.uploads.dir.
 */
@Service
@Slf4j
public class ArchivoService {

    // Tipos permitidos (PDF, imagen, GIF o, para ejercicios, video corto) y la extensión con la que se guardan
    private static final Map<String, String> EXTENSIONES = Map.of(
            "application/pdf", ".pdf",
            "image/jpeg", ".jpg",
            "image/png", ".png",
            "image/webp", ".webp",
            "image/gif", ".gif",
            "video/webm", ".webm",
            "video/mp4", ".mp4");

    private final Path directorioBase;

    /**
     * Máximo de un certificado, una foto o el logo: 5 MB, lo mismo que controla el panel (MAX_MB_APTO en
     * services/certificados.js). El límite general de Spring (10 MB) es para los videos de los ejercicios.
     */
    public static final int MAX_MB_DOCUMENTO = 5;

    /** @throws IllegalArgumentException si el archivo pasa los {@value #MAX_MB_DOCUMENTO} MB */
    public static void controlarTamano(MultipartFile archivo) {
        if (archivo != null && archivo.getSize() > MAX_MB_DOCUMENTO * 1024L * 1024L) {
            throw new IllegalArgumentException("El archivo supera el máximo de " + MAX_MB_DOCUMENTO
                    + " MB: probá con una foto más liviana o un PDF");
        }
    }

    public ArchivoService(@Value("${summit.uploads.dir}") String directorio) throws IOException {
        this.directorioBase = Paths.get(directorio).toAbsolutePath().normalize();
        Files.createDirectories(directorioBase);
    }

    public record Archivo(Resource recurso, String tipo, String nombre) {}

    /**
     * Guarda un PDF o una imagen y devuelve la ruta relativa (ej. "certificados/socio-4-uuid.pdf").
     */
    public String guardar(MultipartFile archivo, String carpeta, String prefijo) {
        if (archivo == null || archivo.isEmpty()) {
            throw new IllegalArgumentException("Adjuntá el archivo (PDF o imagen)");
        }
        controlarTamano(archivo);
        String tipo = detectarTipo(archivo);
        String rutaRelativa = carpeta + "/" + prefijo + "-" + UUID.randomUUID() + EXTENSIONES.get(tipo);
        Path destino = resolver(rutaRelativa);
        try (InputStream in = archivo.getInputStream()) {
            Files.createDirectories(destino.getParent());
            Files.copy(in, destino);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo guardar el archivo", e);
        }
        return rutaRelativa;
    }

    /**
     * Guarda la demostración de un ejercicio (GIF, video WebM o MP4, o imagen WEBP, PNG o JPG) y devuelve la ruta relativa.
     */
    public String guardarImagenOGif(MultipartFile archivo, String carpeta, String prefijo) {
        if (archivo == null || archivo.isEmpty()) {
            throw new IllegalArgumentException("Seleccioná un archivo GIF o imagen");
        }
        String tipo = detectarTipoImagenOGif(archivo);
        String rutaRelativa = carpeta + "/" + prefijo + "-" + UUID.randomUUID() + EXTENSIONES.get(tipo);
        Path destino = resolver(rutaRelativa);
        try (InputStream in = archivo.getInputStream()) {
            Files.createDirectories(destino.getParent());
            Files.copy(in, destino);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo guardar el archivo", e);
        }
        return rutaRelativa;
    }

    /**
     * Guarda contenido que ya se validó y armó en el servidor (por ejemplo, una foto vuelta a codificar) y devuelve
     * la ruta relativa, como guardar(...).
     */
    public String guardarContenido(byte[] contenido, String carpeta, String prefijo, String extension) {
        String rutaRelativa = carpeta + "/" + prefijo + "-" + UUID.randomUUID() + extension;
        Path destino = resolver(rutaRelativa);
        try {
            Files.createDirectories(destino.getParent());
            Files.write(destino, contenido);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo guardar el archivo", e);
        }
        return rutaRelativa;
    }

    public Archivo cargar(String rutaRelativa) {
        Path ruta = resolver(rutaRelativa);
        if (!Files.isRegularFile(ruta)) {
            throw new NoSuchElementException("El archivo no está disponible");
        }
        String nombre = ruta.getFileName().toString();
        String tipo = EXTENSIONES.entrySet().stream()
                .filter(e -> nombre.endsWith(e.getValue()))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse("application/octet-stream");
        return new Archivo(new FileSystemResource(ruta), tipo, nombre);
    }

    public void eliminar(String rutaRelativa) {
        try {
            Files.deleteIfExists(resolver(rutaRelativa));
        } catch (IOException e) {
            log.warn("No se pudo eliminar el archivo {}", rutaRelativa, e);
        }
    }

    // Evita que una ruta con "../" salga de la carpeta de archivos (path traversal)
    private Path resolver(String rutaRelativa) {
        Path ruta = directorioBase.resolve(rutaRelativa).normalize();
        if (!ruta.startsWith(directorioBase)) {
            throw new IllegalArgumentException("Ruta de archivo inválida");
        }
        return ruta;
    }

    /**
     * Contenido completo de un archivo guardado (por ejemplo, para que el asistente de IA lea un certificado).
     *
     * <p>Agregado para la IA: AsistenteIaService.analizarGuardado(...) necesita los bytes del certificado que ya
     * está en uploads/certificados para enviárselos al modelo. Usa resolver(...), que impide rutas con "../"
     * (path traversal), así nadie puede leer archivos fuera de la carpeta de subidas.</p>
     */
    public byte[] leer(String rutaRelativa) {
        Path ruta = resolver(rutaRelativa);
        if (!Files.isRegularFile(ruta)) {
            throw new NoSuchElementException("El archivo no está disponible");
        }
        try {
            return Files.readAllBytes(ruta);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo leer el archivo", e);
        }
    }

    // Se revisa la firma del contenido, no la extensión ni el tipo que declara el navegador
    private String detectarTipo(MultipartFile archivo) {
        byte[] c = new byte[12];
        int leidos;
        try (InputStream in = archivo.getInputStream()) {
            leidos = in.readNBytes(c, 0, c.length);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo leer el archivo", e);
        }
        String tipo = tipoDe(java.util.Arrays.copyOf(c, leidos));
        if (tipo == null) {
            throw new IllegalArgumentException("Formato no permitido: subí un PDF, JPG, PNG o WEBP");
        }
        return tipo;
    }

    private String detectarTipoImagenOGif(MultipartFile archivo) {
        byte[] c = new byte[64];
        int leidos;
        try (InputStream in = archivo.getInputStream()) {
            leidos = in.readNBytes(c, 0, c.length);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo leer el archivo", e);
        }
        byte[] cabecera = java.util.Arrays.copyOf(c, leidos);
        String video = tipoDeVideo(cabecera);
        if (video != null) {
            return video;
        }
        if (leidos >= 6 && cabecera[0] == 'G' && cabecera[1] == 'I' && cabecera[2] == 'F'
                && cabecera[3] == '8' && (cabecera[4] == '7' || cabecera[4] == '9') && cabecera[5] == 'a') {
            return "image/gif";
        }
        String tipo = tipoDe(cabecera);
        if (tipo == null || "application/pdf".equals(tipo)) {
            throw new IllegalArgumentException("Formato no permitido: subí un GIF, un video WebM o MP4, o una imagen WEBP, PNG o JPG");
        }
        return tipo;
    }

    // WebM: empieza con la firma EBML (1A 45 DF A3) y declara el tipo "webm" en la cabecera. MP4: "ftyp" en el byte 4.
    static String tipoDeVideo(byte[] c) {
        if (c.length >= 4 && (c[0] & 0xFF) == 0x1A && (c[1] & 0xFF) == 0x45 && (c[2] & 0xFF) == 0xDF && (c[3] & 0xFF) == 0xA3
                && new String(c, java.nio.charset.StandardCharsets.ISO_8859_1).contains("webm")) {
            return "video/webm";
        }
        if (c.length >= 8 && c[4] == 'f' && c[5] == 't' && c[6] == 'y' && c[7] == 'p') {
            return "video/mp4";
        }
        return null;
    }

    /**
     * Tipo real (PDF, JPG, PNG o WEBP) según los primeros bytes del contenido; null si no es ninguno.
     *
     * <p>Cada formato empieza con una "firma" fija (magic bytes): un PDF con "%PDF", un JPG con FF D8 FF,
     * un PNG con 89 "PNG" y un WEBP con "RIFF....WEBP". Se mira el contenido y no la extensión del nombre,
     * que se puede cambiar a mano. Es "public static" para que también lo use el asistente de IA
     * (antes era una parte privada de la validación de subidas).</p>
     */
    public static String tipoDe(byte[] c) {
        int leidos = c.length;
        if (leidos >= 4 && c[0] == '%' && c[1] == 'P' && c[2] == 'D' && c[3] == 'F') {
            return "application/pdf";
        }
        if (leidos >= 3 && (c[0] & 0xFF) == 0xFF && (c[1] & 0xFF) == 0xD8 && (c[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (leidos >= 4 && (c[0] & 0xFF) == 0x89 && c[1] == 'P' && c[2] == 'N' && c[3] == 'G') {
            return "image/png";
        }
        if (leidos >= 12 && c[0] == 'R' && c[1] == 'I' && c[2] == 'F' && c[3] == 'F'
                && c[8] == 'W' && c[9] == 'E' && c[10] == 'B' && c[11] == 'P') {
            return "image/webp";
        }
        return null;
    }
}
