package com.summit.backend.service.facial;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Cifrado de los vectores faciales con AES-256-GCM. Cada vector se guarda como IV (12 bytes) + texto cifrado con su
 * etiqueta de autenticación. El id del socio va como dato asociado: un vector copiado a la fila de otro socio no se
 * puede descifrar.
 *
 * <p>Un vector son 384 números float32 little-endian (1.536 bytes), como los arma summit-facial: 128 de SFace y 256 del
 * modelo de Intel, cada parte normalizada y el total también. Hasta la V7 eran 128 (solo SFace): esos vectores quedan en
 * la base y se siguen pudiendo leer, pero summit-facial no los usa (no se pueden comparar con los nuevos).</p>
 */
@Component
@RequiredArgsConstructor
public class CifradoFacial {

    public static final int DIMENSION = 384;
    public static final int BYTES_VECTOR = DIMENSION * 4;
    private static final int BYTES_IV = 12;
    private static final int BITS_ETIQUETA = 128;
    // Lo que ocupa un vector cifrado del reconocedor actual: IV + vector + etiqueta
    public static final int BYTES_CIFRADO = BYTES_IV + BYTES_VECTOR + BITS_ETIQUETA / 8;
    private static final SecureRandom AZAR = new SecureRandom();

    private final ConfiguracionFacial configuracion;

    public byte[] cifrar(byte[] vector, long idUsuario) {
        byte[] iv = new byte[BYTES_IV];
        AZAR.nextBytes(iv);
        byte[] cifrado = operar(Cipher.ENCRYPT_MODE, iv, vector, idUsuario);
        return ByteBuffer.allocate(BYTES_IV + cifrado.length).put(iv).put(cifrado).array();
    }

    public byte[] descifrar(byte[] guardado, long idUsuario) {
        byte[] iv = Arrays.copyOfRange(guardado, 0, BYTES_IV);
        return operar(Cipher.DECRYPT_MODE, iv, Arrays.copyOfRange(guardado, BYTES_IV, guardado.length), idUsuario);
    }

    private byte[] operar(int modo, byte[] iv, byte[] datos, long idUsuario) {
        if (configuracion.clave() == null) {
            throw new IllegalStateException("El reconocimiento facial está apagado: falta FACIAL_CLAVE");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(modo, configuracion.clave(), new GCMParameterSpec(BITS_ETIQUETA, iv));
            cipher.updateAAD(ByteBuffer.allocate(Long.BYTES).putLong(idUsuario).array());
            return cipher.doFinal(datos);
        } catch (GeneralSecurityException e) {
            // Con DECRYPT: la clave cambió, el dato se alteró o es de otro socio
            throw new IllegalStateException("No se pudo " + (modo == Cipher.ENCRYPT_MODE ? "cifrar" : "descifrar")
                    + " un vector facial: ¿cambió FACIAL_CLAVE?", e);
        }
    }

    /**
     * Lee un vector en base64 y revisa que sea lo que manda summit-facial: DIMENSION números finitos, normalizado (largo
     * 1). Devuelve los bytes.
     */
    public static byte[] leerVector(String base64) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64 == null ? "" : base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("El vector facial no es base64 válido");
        }
        if (bytes.length != BYTES_VECTOR) {
            throw new IllegalArgumentException("El vector facial tiene que tener " + DIMENSION + " valores");
        }
        ByteBuffer numeros = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        double suma = 0;
        for (int i = 0; i < DIMENSION; i++) {
            float valor = numeros.getFloat();
            if (!Float.isFinite(valor)) {
                throw new IllegalArgumentException("El vector facial tiene valores inválidos");
            }
            suma += (double) valor * valor;
        }
        double largo = Math.sqrt(suma);
        if (largo < 0.9 || largo > 1.1) {
            throw new IllegalArgumentException("El vector facial no está normalizado");
        }
        return bytes;
    }

    /**
     * Si un vector guardado es del reconocedor actual. Se ve por el tamaño, sin descifrarlo: los de antes de la V7 (solo
     * SFace, 128 números) ocupan 540 bytes.
     */
    public static boolean vigente(byte[] guardado) {
        return guardado != null && guardado.length == BYTES_CIFRADO;
    }

    public static String base64(byte[] vector) {
        return Base64.getEncoder().encodeToString(vector);
    }
}
