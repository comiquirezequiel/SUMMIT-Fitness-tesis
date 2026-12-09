package com.summit.backend.service.facial;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Configuración del ingreso por reconocimiento facial (application-local.properties):
 * <ul>
 *   <li>FACIAL_TOKEN: la clave con que el servicio de la cámara (summit-facial) se identifica ante el backend.</li>
 *   <li>FACIAL_CLAVE: la clave AES de 256 bits, en base64, con que se cifran los vectores en la base.</li>
 * </ul>
 * Las dos son opcionales: sin alguna de ellas el ingreso facial queda apagado y el resto del sistema anda igual.
 * Una FACIAL_CLAVE mal formada, en cambio, frena el arranque: es mejor enterarse ahí que con los vectores ilegibles.
 */
@Component
public class ConfiguracionFacial {

    private final byte[] token;
    private final SecretKey clave;
    private final int recientesMax;

    public ConfiguracionFacial(@Value("${summit.facial.token:}") String token,
                               @Value("${summit.facial.clave:}") String claveBase64,
                               @Value("${summit.facial.recientes-max:5}") int recientesMax) {
        if (!token.isBlank() && token.trim().length() < 32) {
            throw new IllegalStateException("FACIAL_TOKEN es muy corto: tiene que tener 32 caracteres o más "
                    + "(ver application-local.properties.example)");
        }
        this.token = token.isBlank() ? null : token.trim().getBytes(StandardCharsets.UTF_8);
        this.clave = claveBase64.isBlank() ? null : leerClave(claveBase64.trim());
        this.recientesMax = Math.max(0, recientesMax);
    }

    private static SecretKey leerClave(String base64) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("FACIAL_CLAVE no es base64 válido (ver application-local.properties.example)");
        }
        if (bytes.length != 32) {
            throw new IllegalStateException("FACIAL_CLAVE tiene que ser de 32 bytes (256 bits) en base64; tiene "
                    + bytes.length + " (ver application-local.properties.example)");
        }
        return new SecretKeySpec(bytes, "AES");
    }

    /** Con las dos claves configuradas. */
    public boolean habilitado() {
        return token != null && clave != null;
    }

    /** Compara en tiempo constante: la respuesta no deja adivinar el token de a un carácter. */
    public boolean tokenValido(String recibido) {
        return token != null && recibido != null
                && MessageDigest.isEqual(token, recibido.getBytes(StandardCharsets.UTF_8));
    }

    SecretKey clave() {
        return clave;
    }

    /** Lecturas recientes que se guardan por socio además de las del alta (la nueva reemplaza a la más vieja). */
    public int recientesMax() {
        return recientesMax;
    }
}
