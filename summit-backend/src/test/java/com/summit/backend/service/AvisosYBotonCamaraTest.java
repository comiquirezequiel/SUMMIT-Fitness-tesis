package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.controller.FacialDispositivoController;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.security.DispositivoFacialFilter;
import com.summit.backend.service.facial.EventosFaciales;
import com.summit.backend.service.facial.PedidosCamara;
import com.summit.backend.service.facial.ReconocimientoFacialService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El aviso de cada ingreso en la barra de arriba del panel y el botón para prender y apagar la cámara.
 */
class AvisosYBotonCamaraTest extends PruebaIntegracion {

    private static final String TOKEN_CAMARA = "token-de-prueba-del-servicio-de-la-camara-facial";

    @Autowired AvisosIngreso avisos;
    @Autowired EventosFaciales eventos;
    @Autowired PedidosCamara pedidos;
    @Autowired ReconocimientoFacialService facial;

    @BeforeEach
    void camaraPrendida() {
        eventos.encender(true);
        eventos.actualizarEstado("SIN_ROSTRO", "Acercate a la cámara");
    }

    @AfterEach
    void dejarlaPrendida() {
        pedidos.cancelarActivo("fin del test");
        eventos.devolver();
        eventos.encender(true);
    }

    // ---- Avisos de ingreso ----

    @Test
    void cadaIngresoPorDniLlegaAlAvisoConSuResumen() throws Exception {
        Usuario alDia = socioAlDia();
        Usuario sinPlan = socio();
        String recepcion = token(usuario(Rol.RECEPCION));
        long desde = avisos.desde(0).seq();

        verificar(recepcion, alDia.getDni());
        verificar(recepcion, sinPlan.getDni());
        verificar(recepcion, "99999999");

        List<AvisosIngreso.Aviso> nuevos = avisos.desde(desde).avisos();
        assertThat(nuevos).extracting(AvisosIngreso.Aviso::nombre)
                .containsExactly(alDia.getNombreCompleto(), sinPlan.getNombreCompleto(), "DNI 99999999");
        assertThat(nuevos.get(0).permitido()).isTrue();
        assertThat(nuevos.get(0).detalle()).contains("días de cuota");
        assertThat(nuevos.get(0).metodo()).isEqualTo("DNI");
        assertThat(nuevos.get(1).permitido()).isFalse();
        assertThat(nuevos.get(1).detalle()).contains("No tiene una membresía activa");
        assertThat(nuevos.get(2).tipo()).isEqualTo(AvisosIngreso.DESCONOCIDO);
        assertThat(nuevos.get(2).permitido()).isFalse();
        assertThat(nuevos.get(2).detalle()).contains("No es socio");

        // El panel los pide por su API; con desde=-1 (recién abierto) vienen como historial
        mvc.perform(get("/api/asistencia/avisos").param("desde", String.valueOf(desde)).header("Authorization", recepcion))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avisos.length()").value(3))
                .andExpect(jsonPath("$.ahora").exists());
        assertThat(avisos.desde(-1).avisos()).isNotEmpty().hasSizeLessThanOrEqualTo(10);
        mvc.perform(get("/api/asistencia/avisos").header("Authorization", token(usuario(Rol.PROFESOR))))
                .andExpect(status().isForbidden());
    }

    private void verificar(String token, String dni) throws Exception {
        mvc.perform(post("/api/asistencia/molinete/verificar").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"dni\":\"" + dni + "\"}"));
    }

    // ---- Botón de la cámara ----

    @Test
    void apagadaElServicioSeEnteraYSoloRecibeAltas() throws Exception {
        String recepcion = token(usuario(Rol.RECEPCION));
        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(header().string(FacialDispositivoController.ENCABEZADO_CAMARA, "ENCENDIDA"));

        mvc.perform(post("/api/facial/camara").header("Authorization", recepcion)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"encendida\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.camara.encendida").value(false))
                .andExpect(jsonPath("$.camara.boton").value("APAGANDO"));

        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(status().isNoContent())
                .andExpect(header().string(FacialDispositivoController.ENCABEZADO_CAMARA, "APAGADA"));
        // El servicio soltó la cámara y lo cuenta
        mvc.perform(post(DispositivoFacialFilter.RUTAS + "estado").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"fase\":\"APAGADA\",\"mensaje\":\"Cámara apagada\"}"))
                .andExpect(header().string(FacialDispositivoController.ENCABEZADO_CAMARA, "APAGADA"));
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.APAGADA);

        // Apagada igual se puede hacer un alta: el servicio prende la cámara solo para eso (para reconocer sigue apagada)
        Usuario socio = socio();
        ReconocimientoFacialService.EstadoSocioDTO estadoSocio = facial.estadoSocio(socio.getIdUsuario());
        assertThat(estadoSocio.camaraDisponible()).isTrue();
        assertThat(estadoSocio.camaraApagada()).isTrue();
        // "Nuevo socio" lo pregunta antes de que el socio exista
        mvc.perform(get("/api/facial/disponibilidad").header("Authorization", recepcion))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.habilitado").value(true))
                .andExpect(jsonPath("$.camaraDisponible").value(true))
                .andExpect(jsonPath("$.camaraApagada").value(true));
        mvc.perform(get("/api/facial/disponibilidad").header("Authorization", token(usuario(Rol.PROFESOR))))
                .andExpect(status().isForbidden());
        PedidosCamara.PedidoDTO alta = facial.pedirAlta(socio.getIdUsuario(), true, false, null);
        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(alta.id()))
                .andExpect(header().string(FacialDispositivoController.ENCABEZADO_CAMARA, "APAGADA"));
        // Mientras la hace, el botón lo muestra; cuando el servicio la vuelve a soltar, otra vez apagada
        mvc.perform(post(DispositivoFacialFilter.RUTAS + "pedidos/" + alta.id() + "/progreso")
                        .header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mensaje\":\"Mirá de frente a la cámara\",\"capturas\":1,\"total\":5}"))
                .andExpect(status().isNoContent());
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.ALTA);
        assertThat(eventos.encendida()).isFalse();
        pedidos.cancelar(alta.id());
        eventos.actualizarEstado(EventosFaciales.APAGADA, "Cámara apagada desde el panel");
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.APAGADA);

        // Se vuelve a prender: "prendiendo" hasta que el servicio abre la cámara
        assertThat(facial.encenderCamara(true).camara().boton()).isEqualTo(EventosFaciales.Boton.PRENDIENDO);
        eventos.actualizarEstado("SIN_ROSTRO", "Acercate a la cámara");
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.PRENDIDA);
    }

    @Test
    void conElProgramaCerradoYSinPoderAbrirloNoSePideElAlta() {
        // En los tests no hay summit.facial.tarea-servicio ni carpeta-servicio: el backend no lo puede abrir
        eventos.actualizarEstado(EventosFaciales.SERVICIO_CERRADO, "");
        eventos.encender(false);
        Usuario socio = socio();
        ReconocimientoFacialService.EstadoSocioDTO estadoSocio = facial.estadoSocio(socio.getIdUsuario());
        assertThat(estadoSocio.camaraDisponible()).isFalse();
        assertThat(estadoSocio.motivoSinCamara()).contains("no está conectada");
        assertThatThrownBy(() -> facial.pedirAlta(socio.getIdUsuario(), true, false, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no está conectada");
    }

    @Test
    void alAnularUnIngresoSaleDelAvisoYLaCamaraSeEntera() throws Exception {
        Usuario alDia = socioAlDia();
        String recepcion = token(usuario(Rol.RECEPCION));
        long desde = avisos.desde(0).seq();
        verificar(recepcion, alDia.getDni());
        Long idLog = avisos.desde(desde).avisos().get(0).idLog();
        long antesDeAnular = avisos.desde(0).seq();
        eventos.tomarOlvidados();

        mvc.perform(post("/api/asistencia/ingresos/" + idLog + "/anular").header("Authorization", recepcion)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idUsuario").value(alDia.getIdUsuario()));

        // El aviso desaparece del historial y el panel abierto se entera para sacarlo
        assertThat(avisos.desde(desde).avisos()).extracting(AvisosIngreso.Aviso::idLog).doesNotContain(idLog);
        assertThat(avisos.desde(-1).avisos()).extracting(AvisosIngreso.Aviso::idLog).doesNotContain(idLog);
        assertThat(avisos.desde(antesDeAnular).anulados()).containsExactly(idLog);
        // La cámara se entera una sola vez de que lo puede volver a registrar
        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(header().string(FacialDispositivoController.ENCABEZADO_OLVIDAR,
                        String.valueOf(alDia.getIdUsuario())));
        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(header().doesNotExist(FacialDispositivoController.ENCABEZADO_OLVIDAR));
    }

    @Test
    void apagarCancelaElAltaQueEstabaEnCurso() {
        Usuario socio = socio();
        PedidosCamara.PedidoDTO alta = facial.pedirAlta(socio.getIdUsuario(), true, false, null);
        pedidos.tomarPendiente();

        facial.encenderCamara(false);

        assertThat(pedidos.ver(alta.id()).estado()).isEqualTo(PedidosCamara.Estado.CANCELADO);
        assertThatThrownBy(() -> pedidos.progreso(alta.id(), "Quedate quieto", 1, 5))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sinElProgramaDeLaCamaraAvisaQueHacer() {
        // El servicio se cerró. En los tests no hay summit.facial.carpeta-servicio: no se lo puede abrir desde acá
        eventos.actualizarEstado(EventosFaciales.SERVICIO_CERRADO, "");
        eventos.encender(false);
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.APAGADA);

        ReconocimientoFacialService.CamaraDTO r = facial.encenderCamara(true);

        assertThat(r.camara().encendida()).isTrue();
        assertThat(r.camara().conectada()).isFalse();
        assertThat(r.camara().boton()).isEqualTo(EventosFaciales.Boton.SIN_SERVICIO);
        assertThat(r.aviso()).contains("no está corriendo");
    }

    @Test
    void laVentanaDeLaFotoPidePrestadaLaCamaraYLaDevuelve() throws Exception {
        String recepcion = token(usuario(Rol.RECEPCION));
        mvc.perform(post("/api/facial/camara/prestamo").header("Authorization", recepcion))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.camara.boton").value("PRESTADA"));

        // El servicio se entera y suelta la cámara; mientras tanto no recibe pedidos ni se piden altas
        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(status().isNoContent())
                .andExpect(header().string(FacialDispositivoController.ENCABEZADO_CAMARA, "PRESTADA"));
        eventos.actualizarEstado(EventosFaciales.APAGADA, "Cámara prestada para una foto");
        Usuario socio = socio();
        assertThatThrownBy(() -> facial.pedirAlta(socio.getIdUsuario(), true, false, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("foto");
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.PRESTADA);

        // Se cerró la ventana: la vuelve a tomar ("prendiendo" hasta que la abre)
        mvc.perform(delete("/api/facial/camara/prestamo").header("Authorization", recepcion))
                .andExpect(status().isNoContent());
        mvc.perform(get(DispositivoFacialFilter.RUTAS + "pedido").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(header().string(FacialDispositivoController.ENCABEZADO_CAMARA, "ENCENDIDA"));
        assertThat(eventos.estado().boton()).isEqualTo(EventosFaciales.Boton.PRENDIENDO);
    }

    @Test
    void elPrestamoVenceSoloSiNadieLoDevuelve() {
        eventos.prestar(java.time.Duration.ofMillis(-1)); // ya vencido: el navegador se cerró sin avisar
        assertThat(eventos.prestada()).isFalse();
        assertThat(eventos.camaraPedida()).isEqualTo(EventosFaciales.PEDIDA_ENCENDIDA);
        // Apagada desde el botón, el préstamo no la prende
        eventos.encender(false);
        eventos.prestar(java.time.Duration.ofSeconds(60));
        assertThat(eventos.camaraPedida()).isEqualTo(EventosFaciales.PEDIDA_APAGADA);
    }

    @Test
    void elBotonEsSoloDelPersonalDeRecepcion() throws Exception {
        mvc.perform(post("/api/facial/camara").header("Authorization", token(usuario(Rol.PROFESOR)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"encendida\":false}"))
                .andExpect(status().isForbidden());
        assertThat(eventos.encendida()).isTrue();
    }
}
