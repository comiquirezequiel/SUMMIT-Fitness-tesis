package com.summit.backend.config;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cómo se sincronizan las contraindicaciones de los ejercicios base con el catálogo: manda el catálogo (también
 * cuando QUITA una etiqueta), pero se respeta lo que el gimnasio agregó o sacó a mano.
 */
class DataSeederContraindicacionesTest {

    @Test
    void sinSaberQuePusoAntesElCatalogoMandaElCatalogo() {
        // Etiqueta vieja de una versión anterior del catálogo (CERVICAL en el crunch): se limpia
        assertThat(DataSeeder.sincronizarContraindicaciones("HERNIA,LUMBAR,CERVICAL", null, "HERNIA,LUMBAR,OSTEOPOROSIS"))
                .isEqualTo("HERNIA,LUMBAR,OSTEOPOROSIS");
        assertThat(DataSeeder.sincronizarContraindicaciones("HOMBRO", null, "")).isNull();
    }

    @Test
    void elCatalogoQuitaYAgregaEtiquetas() {
        assertThat(DataSeeder.sincronizarContraindicaciones("HOMBRO,CERVICAL", "HOMBRO,CERVICAL", "CERVICAL"))
                .isEqualTo("CERVICAL");
        assertThat(DataSeeder.sincronizarContraindicaciones("HOMBRO", "HOMBRO", "HOMBRO,EPILEPSIA"))
                .isEqualTo("HOMBRO,EPILEPSIA");
    }

    @Test
    void respetaLoQueCambioElGimnasio() {
        // El gimnasio agregó RODILLA y sacó LUMBAR; el catálogo saca HOMBRO
        assertThat(DataSeeder.sincronizarContraindicaciones("HOMBRO,CARDIACO,RODILLA", "HOMBRO,LUMBAR,CARDIACO", "LUMBAR,CARDIACO"))
                .isEqualTo("CARDIACO,RODILLA");
    }

    @Test
    void siNoCambiaNadaDevuelveLoMismo() {
        String actuales = "HOMBRO, CARDIACO";
        assertThat(DataSeeder.sincronizarContraindicaciones(actuales, "HOMBRO,CARDIACO", "HOMBRO,CARDIACO")).isSameAs(actuales);
        assertThat(DataSeeder.sincronizarContraindicaciones(null, null, null)).isNull();
    }

    @Test
    void reconoceCopiasConTildesRotas() {
        assertThat(DataSeeder.copiaConTildesRotas("Jal?n al pecho", Set.of("jalon al pecho"))).isTrue();
        assertThat(DataSeeder.copiaConTildesRotas("Jalón al pecho", Set.of("jalon al pecho"))).isFalse();
    }
}
