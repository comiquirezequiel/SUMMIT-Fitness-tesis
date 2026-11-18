package com.summit.backend;

import com.summit.backend.model.Plan;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.PagoHistorialRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El cobro de recepción llamando a la API como lo hace el panel: la clave del intento (encabezado Idempotency-Key) y el
 * aviso de cobro repetido.
 */
class CobrosHttpTest extends PruebaIntegracion {

    @Autowired PagoHistorialRepository pagoHistorialRepository;

    private MockHttpServletRequestBuilder cobrar(String recepcion, Usuario socio, Plan plan, String clave, boolean confirmarRepetido) {
        MockHttpServletRequestBuilder pedido = post("/api/pagos").header("Authorization", recepcion)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"idUsuario\":" + socio.getIdUsuario() + ",\"idPlan\":" + plan.getIdPlan()
                        + ",\"metodoPago\":\"EFECTIVO\",\"totalMostrado\":10000,\"confirmarRepetido\":" + confirmarRepetido + "}");
        return clave == null ? pedido : pedido.header("Idempotency-Key", clave);
    }

    private long pagosDe(Usuario socio) {
        return pagoHistorialRepository.findByUsuarioIdUsuarioOrderByFechaPagoDesc(socio.getIdUsuario()).size();
    }

    @Test
    void sinLaClaveDelIntentoNoSeCobra() throws Exception {
        String recepcion = token(usuario(Rol.RECEPCION));
        Usuario socio = socio();
        mvc.perform(cobrar(recepcion, socio, plan(10000, null), null, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("clave del intento")));
        assertThat(pagosDe(socio)).isZero();
    }

    @Test
    void elMismoPedidoRepetidoDevuelveElMismoCobro() throws Exception {
        String recepcion = token(usuario(Rol.RECEPCION));
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        String primero = mvc.perform(cobrar(recepcion, socio, plan, "clave-1", false))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String repetido = mvc.perform(cobrar(recepcion, socio, plan, "clave-1", false))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat(repetido).isEqualTo(primero);
        assertThat(pagosDe(socio)).isEqualTo(1);
    }

    @Test
    void otroPuestoQueCobraEnseguidaTieneQueConfirmar() throws Exception {
        String recepcion = token(usuario(Rol.RECEPCION));
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        mvc.perform(cobrar(recepcion, socio, plan, "puesto-1", false)).andExpect(status().isCreated());

        mvc.perform(cobrar(recepcion, socio, plan, "puesto-2", false))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.codigo").value("COBRO_REPETIDO"))
                .andExpect(jsonPath("$.error").value(containsString("hace instantes")));
        assertThat(pagosDe(socio)).isEqualTo(1);

        mvc.perform(cobrar(recepcion, socio, plan, "puesto-2", true)).andExpect(status().isCreated());
        assertThat(pagosDe(socio)).isEqualTo(2);
    }
}
