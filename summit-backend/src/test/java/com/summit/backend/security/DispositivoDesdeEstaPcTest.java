package com.summit.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El servicio de la cámara solo se acepta desde la misma PC del backend: con el token copiado, desde otra PC de la red
 * no se pueden bajar los vectores faciales ni registrar ingresos.
 */
class DispositivoDesdeEstaPcTest {

    private static boolean desde(String ip) {
        MockHttpServletRequest pedido = new MockHttpServletRequest("GET", DispositivoFacialFilter.RUTAS + "plantillas");
        pedido.setRemoteAddr(ip);
        return DispositivoFacialFilter.desdeEstaPc(pedido);
    }

    @Test
    void laMismaPcPasa() {
        assertThat(desde("127.0.0.1")).isTrue();
        assertThat(desde("0:0:0:0:0:0:0:1")).isTrue();
        assertThat(desde("::1")).isTrue();
    }

    @Test
    void otraPcDeLaRedNo() {
        assertThat(desde("192.168.1.77")).isFalse();
        assertThat(desde("10.0.0.5")).isFalse();
        assertThat(desde("fe80::1")).isFalse();
    }

    @Test
    void sinIpNo() {
        assertThat(desde(null)).isFalse();
        assertThat(desde("")).isFalse();
    }
}
