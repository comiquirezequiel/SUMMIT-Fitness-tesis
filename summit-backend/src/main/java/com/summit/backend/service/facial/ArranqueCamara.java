package com.summit.backend.service.facial;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Abre el programa de la cámara (summit-facial) cuando recepción prende la cámara desde el panel y el programa no está
 * corriendo. Hay dos formas, según dónde corre el backend:
 * <ul>
 *   <li><b>En la PC del gimnasio</b> (summit.facial.tarea-servicio, lo configura instalar-facial.ps1): el backend es un
 *   servicio de Windows. Corre aparte de la sesión de recepción, sin escritorio, y desde ahí la webcam no anda. Por eso
 *   no abre el programa él mismo: le pide a Windows que corra la tarea "SUMMIT - Camara" (schtasks /Run), que lo abre
 *   dentro de la sesión del usuario de recepción, donde la webcam sí anda. instalar-facial.ps1 le da permiso al backend
 *   para correr esa tarea (y solo esa).</li>
 *   <li><b>En desarrollo</b> (summit.facial.carpeta-servicio): el backend lo levanta uno mismo, desde su propia sesión,
 *   así que abre el programa directamente: {@code .venv\Scripts\pythonw.exe servicio.py --registro logs\camara.log}.</li>
 * </ul>
 * El programa no se abre dos veces (toma un puerto local como cerrojo, y la tarea no admite dos a la vez).
 */
@Component
public class ArranqueCamara {

    private static final Logger log = LoggerFactory.getLogger(ArranqueCamara.class);
    private static final long ESPERA_SCHTASKS_S = 15;

    private final String tarea;
    private final Path carpeta;

    public ArranqueCamara(@Value("${summit.facial.tarea-servicio:}") String tarea,
                          @Value("${summit.facial.carpeta-servicio:}") String carpeta) {
        this.tarea = nombreTarea(tarea);
        this.carpeta = carpeta == null || carpeta.isBlank() ? null : Path.of(carpeta.trim());
    }

    /**
     * La tarea como la entiende schtasks: "\SUMMIT\SUMMIT - Camara". En application.properties va con barras comunes
     * (/SUMMIT/SUMMIT - Camara), porque ahí la barra invertida es un carácter especial.
     */
    static String nombreTarea(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        String nombre = valor.trim().replace('/', '\\');
        return nombre.startsWith("\\") ? nombre : "\\" + nombre;
    }

    public boolean configurado() {
        return tarea != null || carpeta != null;
    }

    /** Abre el programa. Devuelve el motivo si no pudo, o null si arrancó. */
    public synchronized String arrancar() {
        if (tarea != null) {
            return correrTarea();
        }
        if (carpeta != null) {
            return abrirDesdeCarpeta();
        }
        return "no está configurado cómo abrirlo (summit.facial.tarea-servicio o summit.facial.carpeta-servicio)";
    }

    private String correrTarea() {
        try {
            Process proceso = new ProcessBuilder(List.of("schtasks.exe", "/Run", "/TN", tarea))
                    .redirectErrorStream(true)
                    .start();
            if (!proceso.waitFor(ESPERA_SCHTASKS_S, TimeUnit.SECONDS)) {
                proceso.destroyForcibly();
                return "Windows no respondió al pedir la tarea " + tarea;
            }
            String salida = new String(proceso.getInputStream().readAllBytes(), Charset.defaultCharset()).trim();
            if (proceso.exitValue() != 0) {
                log.warn("schtasks /Run {} terminó con código {}: {}", tarea, proceso.exitValue(), salida);
                return "Windows no dejó abrir la tarea " + tarea + " (" + (salida.isEmpty() ? "código "
                        + proceso.exitValue() : salida) + "). Corré instalar-facial.ps1 -Actualizar como administrador";
            }
            log.info("Se pidió la tarea {} desde el panel: abre el programa de la cámara en la sesión de recepción",
                    tarea);
            return null;
        } catch (IOException | RuntimeException e) {
            log.warn("No se pudo correr schtasks para {}: {}", tarea, e.getMessage());
            return "no se pudo pedir la tarea " + tarea + ": " + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "se interrumpió el pedido de la tarea " + tarea;
        }
    }

    private String abrirDesdeCarpeta() {
        Path python = carpeta.resolve(".venv").resolve("Scripts").resolve("pythonw.exe");
        if (!Files.isRegularFile(python)) {
            python = carpeta.resolve(".venv").resolve("bin").resolve("python");
        }
        if (!Files.isRegularFile(python) || !Files.isRegularFile(carpeta.resolve("servicio.py"))) {
            return "no se encontró summit-facial (con su .venv) en " + carpeta;
        }
        try {
            new ProcessBuilder(List.of(python.toString(), "servicio.py", "--registro",
                    carpeta.resolve("logs").resolve("camara.log").toString()))
                    .directory(carpeta.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            log.info("Se abrió el programa de la cámara desde el panel ({})", carpeta);
            return null;
        } catch (IOException | RuntimeException e) {
            log.warn("No se pudo abrir el programa de la cámara en {}: {}", carpeta, e.getMessage());
            return "no se pudo abrir: " + e.getMessage();
        }
    }
}
