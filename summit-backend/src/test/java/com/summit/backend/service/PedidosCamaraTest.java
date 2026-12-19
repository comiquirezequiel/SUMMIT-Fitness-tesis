package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.model.Rol;
import com.summit.backend.model.TipoPlantillaFacial;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.ConsentimientoBiometricoRepository;
import com.summit.backend.repository.PerfilSocioRepository;
import com.summit.backend.repository.PlantillaFacialRepository;
import com.summit.backend.security.DispositivoFacialFilter;
import com.summit.backend.service.facial.CifradoFacial;
import com.summit.backend.service.facial.EventosFaciales;
import com.summit.backend.service.facial.PedidosCamara;
import com.summit.backend.service.facial.ReconocimientoFacialService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fase 4: recepción pide desde el panel un alta facial y el servicio de la cámara la hace. Para la foto del socio, en
 * cambio, el servicio le presta la cámara al navegador.
 */
class PedidosCamaraTest extends PruebaIntegracion {

    private static final String TOKEN_CAMARA = "token-de-prueba-del-servicio-de-la-camara-facial";

    @Autowired ReconocimientoFacialService facial;
    @Autowired PedidosCamara pedidos;
    @Autowired EventosFaciales eventos;
    @Autowired PlantillaFacialRepository plantillas;
    @Autowired PerfilSocioRepository perfiles;
    @Autowired ConsentimientoBiometricoRepository consentimientos;

    private String ultimo;

    @BeforeEach
    void camaraConectada() {
        eventos.encender(true);
        eventos.devolver();
        eventos.actualizarEstado("SIN_ROSTRO", "Acercate a la cámara");
    }

    @AfterEach
    void liberarCamara() {
        if (ultimo != null) {
            try {
                pedidos.cancelar(ultimo);
            } catch (RuntimeException yaNoEstaba) {
                // venció o terminó
            }
        }
    }

    private static String vector(int i) {
        ByteBuffer b = ByteBuffer.allocate(CifradoFacial.BYTES_VECTOR).order(ByteOrder.LITTLE_ENDIAN);
        for (int k = 0; k < CifradoFacial.DIMENSION; k++) {
            b.putFloat(k == i ? 1f : 0f);
        }
        return Base64.getEncoder().encodeToString(b.array());
    }

    private static String fotoJpg() throws Exception {
        BufferedImage imagen = new BufferedImage(480, 480, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = imagen.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillOval(140, 100, 200, 260);
        g.dispose();
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        ImageIO.write(imagen, "jpg", salida);
        return Base64.getEncoder().encodeToString(salida.toByteArray());
    }

    @Test
    void altaDesdeElPanelConFotoDeLaMejorCaptura() throws Exception {
        Usuario socio = socio();
        Usuario recepcion = usuario(Rol.RECEPCION);
        PedidosCamara.PedidoDTO pedido = facial.pedirAlta(socio.getIdUsuario(), true, true, recepcion.getEmail());
        ultimo = pedido.id();
        assertThat(pedido.estado()).isEqualTo(PedidosCamara.Estado.PENDIENTE);

        PedidosCamara.PedidoDTO tomado = pedidos.tomarPendiente(); // el servicio de la cámara
        assertThat(tomado.id()).isEqualTo(pedido.id());
        assertThat(pedidos.tomarPendiente()).isNull(); // nadie más lo toma
        pedidos.progreso(pedido.id(), "Captura 2 de 5 lista", 2, 5);
        assertThat(pedidos.ver(pedido.id()).capturas()).isEqualTo(2);

        facial.completarAlta(pedido.id(), List.of(vector(0), vector(1), vector(2)), fotoJpg(), null);

        PedidosCamara.PedidoDTO listo = pedidos.ver(pedido.id());
        assertThat(listo.estado()).isEqualTo(PedidosCamara.Estado.LISTO);
        assertThat(listo.resultado()).contains("3 capturas").contains("foto nueva");
        assertThat(listo.conFoto()).isTrue();
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(socio.getIdUsuario(), TipoPlantillaFacial.ALTA)).isEqualTo(3);
        var perfil = perfiles.findByUsuarioIdUsuario(socio.getIdUsuario()).orElseThrow();
        assertThat(perfil.getFotoUrl()).isNotNull();
        // Queda quién hizo el alta, con el consentimiento
        assertThat(consentimientos.findByUsuarioIdUsuarioAndFechaRetiroIsNull(socio.getIdUsuario())).singleElement()
                .satisfies(c -> assertThat(c.getRegistradoPor().getIdUsuario()).isEqualTo(recepcion.getIdUsuario()));
        ReconocimientoFacialService.EstadoSocioDTO estado = facial.estadoSocio(socio.getIdUsuario());
        assertThat(estado.enrolado()).isTrue();
        assertThat(estado.consentimientoRegistradoPor()).isEqualTo(recepcion.getNombreCompleto());
        assertThat(listo.aviso()).isNull();
    }

    @Test
    void siLaCaraSePareceALaDeOtroElAltaLoAvisa() {
        Usuario parecido = socio();
        Usuario socio = socio();
        ultimo = facial.pedirAlta(socio.getIdUsuario(), true, false, null).id();
        pedidos.tomarPendiente();
        facial.completarAlta(ultimo, List.of(vector(0)), null, List.of(
                new ReconocimientoFacialService.ParecidoDTO(parecido.getIdUsuario(), 0.61),
                new ReconocimientoFacialService.ParecidoDTO(socio.getIdUsuario(), 0.99), // ella misma no cuenta
                new ReconocimientoFacialService.ParecidoDTO(-5L, 0.5), // ya no existe
                new ReconocimientoFacialService.ParecidoDTO(null, null)));
        PedidosCamara.PedidoDTO listo = pedidos.ver(ultimo);
        assertThat(listo.estado()).isEqualTo(PedidosCamara.Estado.LISTO);
        assertThat(listo.conFoto()).isFalse(); // no la pidió
        assertThat(listo.aviso()).contains(parecido.getNombreCompleto() + " (parecido 0,61)")
                .doesNotContain(socio.getNombreCompleto() + " (");
    }

    @Test
    void siLaCamaraNoRespondeNoSeAceptanPedidos() {
        Usuario socio = socio();
        eventos.actualizarEstado(EventosFaciales.SIN_CAMARA, "La cámara no responde");
        ReconocimientoFacialService.EstadoSocioDTO estado = facial.estadoSocio(socio.getIdUsuario());
        assertThat(estado.camaraDisponible()).isFalse();
        assertThat(estado.motivoSinCamara()).contains("no responde");
        // Lo mismo sin ninguna persona (la pantalla "Nuevo socio", antes de que el socio exista)
        ReconocimientoFacialService.DisponibilidadDTO disponibilidad = facial.disponibilidad();
        assertThat(disponibilidad.habilitado()).isTrue();
        assertThat(disponibilidad.camaraDisponible()).isFalse();
        assertThat(disponibilidad.motivoSinCamara()).isEqualTo(estado.motivoSinCamara());
        assertThatThrownBy(() -> facial.pedirAlta(socio.getIdUsuario(), true, false, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no responde");
    }

    @Test
    void siElReconocimientoFallaRecepcionLoVeYNoSePidenAltas() {
        Usuario socio = socio();
        eventos.actualizarEstado(EventosFaciales.FALLA, "El reconocimiento está fallando");
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.FALLA);
        assertThatThrownBy(() -> facial.pedirAlta(socio.getIdUsuario(), true, false, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("fallando");
    }

    @Test
    void sinConsentimientoNoSePideElAlta() {
        Usuario socio = socio();
        assertThatThrownBy(() -> facial.pedirAlta(socio.getIdUsuario(), false, false, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("consentimiento");
    }

    @Test
    void laCamaraAtiendeUnPedidoALaVezYRecepcionPuedeCancelar() {
        Usuario socio = socio();
        Usuario otro = socio();
        PedidosCamara.PedidoDTO alta = facial.pedirAlta(socio.getIdUsuario(), true, false, null);
        ultimo = alta.id();
        assertThatThrownBy(() -> facial.pedirAlta(otro.getIdUsuario(), true, false, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ocupada");

        pedidos.tomarPendiente();
        pedidos.cancelar(alta.id());
        // El servicio, en la próxima vuelta, se entera y deja de capturar
        assertThatThrownBy(() -> pedidos.progreso(alta.id(), "Quedate quieto", 1, 5))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("canceló");
        assertThat(pedidos.ver(alta.id()).estado()).isEqualTo(PedidosCamara.Estado.CANCELADO);
        assertThat(plantillas.existsByUsuarioIdUsuario(socio.getIdUsuario())).isFalse();

        ultimo = facial.pedirAlta(otro.getIdUsuario(), true, false, null).id(); // con el anterior cancelado, queda libre
    }

    @Test
    void enMedioDeUnAltaNoSePrestaLaCamaraParaUnaFoto() {
        Usuario socio = socio();
        ultimo = facial.pedirAlta(socio.getIdUsuario(), true, false, null).id();
        assertThatThrownBy(() -> facial.prestarCamara())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("alta facial");
        assertThat(eventos.prestada()).isFalse();
    }

    @Test
    void elServicioTomaElPedidoPorSuApiYRecepcionLoPidePorLaSuya() throws Exception {
        Usuario socio = socio();
        String recepcion = token(usuario(Rol.RECEPCION));
        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(status().isNoContent());

        String respuesta = mvc.perform(post("/api/facial/socios/" + socio.getIdUsuario() + "/alta")
                        .header("Authorization", recepcion).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"consentimiento\":true,\"usarComoFoto\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tipo").value("ALTA"))
                .andReturn().getResponse().getContentAsString();
        ultimo = respuesta.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("EN_CURSO"))
                .andExpect(jsonPath("$.nombre").value(socio.getNombreCompleto()));
        mvc.perform(get("/api/facial/pedidos/" + ultimo).header("Authorization", token(usuario(Rol.PROFESOR))))
                .andExpect(status().isForbidden());
    }
}
