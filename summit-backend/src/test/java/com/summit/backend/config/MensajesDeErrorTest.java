package com.summit.backend.config;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Qué mensaje de error le llega al usuario: el que escribió SUMMIT, sí; el texto interno de una librería, no.
 */
class MensajesDeErrorTest {

    @Test
    void elMensajeEscritoPorSummitLlegaTalCual() {
        IllegalStateException nuestra = new IllegalStateException("La caja ya está cerrada");
        assertEquals("La caja ya está cerrada", GlobalExceptionHandler.mensajeParaElUsuario(nuestra, "genérico"));
    }

    @Test
    void elMensajeDeUnaLibreriaSeCambiaPorUnoGenerico() {
        IllegalArgumentException deJava = null;
        try {
            UUID.fromString("no-es-un-uuid");
        } catch (IllegalArgumentException e) {
            deJava = e;
        }
        assertEquals("genérico", GlobalExceptionHandler.mensajeParaElUsuario(deJava, "genérico"));
    }

    @Test
    void sinMensajeTambienVaElGenerico() {
        assertEquals("genérico", GlobalExceptionHandler.mensajeParaElUsuario(new IllegalStateException(), "genérico"));
    }
}
