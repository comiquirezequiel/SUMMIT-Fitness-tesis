package com.summit.backend.service.facial;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Cómo abre el botón de la cámara el programa de la cámara (sin abrir nada de verdad). */
class ArranqueCamaraTest {

    @Test
    void laTareaVaConBarrasComunesEnLaConfiguracionYConInvertidasParaWindows() {
        assertThat(ArranqueCamara.nombreTarea("/SUMMIT/SUMMIT - Camara")).isEqualTo("\\SUMMIT\\SUMMIT - Camara");
        assertThat(ArranqueCamara.nombreTarea("SUMMIT/SUMMIT - Camara")).isEqualTo("\\SUMMIT\\SUMMIT - Camara");
        assertThat(ArranqueCamara.nombreTarea("  ")).isNull();
        assertThat(ArranqueCamara.nombreTarea(null)).isNull();
    }

    @Test
    void sinConfiguracionNoAbreNadaYDiceQueFalta() {
        ArranqueCamara arranque = new ArranqueCamara("", "");
        assertThat(arranque.configurado()).isFalse();
        assertThat(arranque.arrancar()).contains("no está configurado");
    }

    @Test
    void conUnaCarpetaSinElProgramaAvisaSinAbrirNada() {
        ArranqueCamara arranque = new ArranqueCamara("", System.getProperty("java.io.tmpdir"));
        assertThat(arranque.configurado()).isTrue();
        assertThat(arranque.arrancar()).contains("no se encontró summit-facial");
    }
}
