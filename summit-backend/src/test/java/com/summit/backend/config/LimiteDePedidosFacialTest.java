package com.summit.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El servicio de la cámara y los paneles están en la misma PC (misma IP): que los paneles lleguen al límite no le puede
 * hacer perder un ingreso a la cámara.
 */
class LimiteDePedidosFacialTest {

    private final RateLimitingFilter filtro = new RateLimitingFilter();

    private int pedir(String metodo, String ruta) throws Exception {
        MockHttpServletRequest pedido = new MockHttpServletRequest(metodo, ruta);
        pedido.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse respuesta = new MockHttpServletResponse();
        filtro.doFilter(pedido, respuesta, new MockFilterChain());
        return respuesta.getStatus();
    }

    @Test
    void losPanelesNoLeQuitanLugarALaCamara() throws Exception {
        int ultimo = 200;
        for (int i = 0; i < 700; i++) {
            ultimo = pedir("GET", "/api/facial/eventos");
        }
        assertThat(ultimo).isEqualTo(429); // el panel sí tiene su límite
        assertThat(pedir("POST", "/api/facial/dispositivo/ingreso")).isEqualTo(200);
    }

    @Test
    void laCamaraTieneSuPropioLimite() throws Exception {
        int ultimo = 200;
        for (int i = 0; i < 700; i++) {
            ultimo = pedir("POST", "/api/facial/dispositivo/estado");
        }
        assertThat(ultimo).isEqualTo(429);
        assertThat(pedir("GET", "/api/facial/eventos")).isEqualTo(200);
    }
}
