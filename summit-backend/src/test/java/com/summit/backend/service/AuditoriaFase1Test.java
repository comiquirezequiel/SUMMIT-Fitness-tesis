package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.model.CertificadoMedico;
import com.summit.backend.model.DebitoAutomatico;
import com.summit.backend.model.Ejercicio;
import com.summit.backend.model.EstadoDebito;
import com.summit.backend.model.EstadoLegalCertificado;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.GrupoMuscular;
import com.summit.backend.model.Plan;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.DebitoAutomaticoRepository;
import com.summit.backend.repository.EjercicioRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lo que corrigió la fase 1 de la auditoría integral: la membresía solo se extiende con un cobro, la baja de un socio
 * corta su débito automático, el cruce de patologías mira el certificado que rige y la gestión del personal tiene sus
 * guardas.
 */
class AuditoriaFase1Test extends PruebaIntegracion {

    @Autowired SocioService socios;
    @Autowired RutinaService rutinas;
    @Autowired DebitoAutomaticoRepository debitos;
    @Autowired EjercicioRepository ejercicios;

    // ---- La membresía solo se extiende con un cobro ----

    @Test
    void nadiePuedeExtenderUnaMembresiaSinUnCobro() throws Exception {
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        String pedido = "{\"idUsuario\":" + socio.getIdUsuario() + ",\"idPlan\":" + plan.getIdPlan() + "}";
        for (Rol rol : new Rol[]{Rol.RECEPCION, Rol.ADMIN}) {
            mvc.perform(post("/api/suscripciones").header("Authorization", token(usuario(rol)))
                            .contentType(MediaType.APPLICATION_JSON).content(pedido))
                    .andExpect(status().isForbidden());
        }
        assertThat(suscripcionRepository.findByUsuarioIdUsuario(socio.getIdUsuario())).isEmpty();
        // La consulta sigue andando
        mvc.perform(get("/api/suscripciones/verificar/" + socio.getIdUsuario()).header("Authorization", token(usuario(Rol.RECEPCION))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cuotaAlDia").value(false));
    }

    // ---- La baja de un socio corta su débito automático ----

    @Test
    void darDeBajaAUnSocioDaDeBajaSuDebitoAutomatico() {
        Usuario socio = socio();
        Usuario recepcion = usuario(Rol.RECEPCION);
        // Sin id de Mercado Pago (nunca llegó a crearse allá): la baja no necesita hablar con Mercado Pago
        DebitoAutomatico debito = debitos.save(DebitoAutomatico.builder()
                .usuario(socio)
                .plan(plan(10000, null))
                .monto(java.math.BigDecimal.valueOf(10000))
                .estado(EstadoDebito.PENDIENTE_AUTORIZACION)
                .emailPagador(socio.getEmail())
                .build());

        socios.cancelarSocio(socio.getIdUsuario(), recepcion.getEmail());

        assertThat(usuarioRepository.findById(socio.getIdUsuario())).get()
                .extracting(Usuario::getEstado).isEqualTo(EstadoUsuario.CANCELADO);
        DebitoAutomatico despues = debitos.findById(debito.getIdDebito()).orElseThrow();
        assertThat(despues.getEstado()).isEqualTo(EstadoDebito.CANCELADO);
        assertThat(despues.getFechaBaja()).isNotNull();
        assertThat(despues.getBajaPor().getIdUsuario()).isEqualTo(recepcion.getIdUsuario());
    }

    @Test
    void sinCredencialDeMercadoPagoLaBajaSeHaceIgualYAvisaQueHayQueCancelarAlla() {
        Usuario socio = socio();
        // La adhesión existe en Mercado Pago, pero esta instalación (la de los tests) no tiene la credencial
        DebitoAutomatico debito = debitos.save(DebitoAutomatico.builder()
                .usuario(socio)
                .plan(plan(10000, null))
                .monto(java.math.BigDecimal.valueOf(10000))
                .estado(EstadoDebito.ACTIVO)
                .mpPreapprovalId("prueba-" + System.nanoTime())
                .emailPagador(socio.getEmail())
                .build());

        String aviso = socios.cancelarSocio(socio.getIdUsuario(), usuario(Rol.RECEPCION).getEmail());

        assertThat(aviso).contains("Mercado Pago").contains("cancelala");
        assertThat(usuarioRepository.findById(socio.getIdUsuario())).get()
                .extracting(Usuario::getEstado).isEqualTo(EstadoUsuario.CANCELADO);
        assertThat(debitos.findById(debito.getIdDebito())).get()
                .extracting(DebitoAutomatico::getEstado).isEqualTo(EstadoDebito.CANCELADO);
    }

    @Test
    void unSocioSinDebitoSeDaDeBajaComoSiempre() {
        Usuario socio = socio();
        socios.cancelarSocio(socio.getIdUsuario(), usuario(Rol.RECEPCION).getEmail());
        assertThat(usuarioRepository.findById(socio.getIdUsuario())).get()
                .extracting(Usuario::getEstado).isEqualTo(EstadoUsuario.CANCELADO);
    }

    // ---- El cruce de patologías mira el certificado que rige ----

    private CertificadoMedico aptoCon(Usuario socio, int venceEnDias, EstadoLegalCertificado estado, String patologias) {
        CertificadoMedico apto = apto(socio, hoy().plusDays(venceEnDias), estado);
        apto.setObservacionesPatologias(patologias);
        return certificadoMedicoRepository.save(apto);
    }

    private Ejercicio ejercicioContraindicadoPara(String etiqueta) {
        return ejercicios.save(Ejercicio.builder()
                .nombre("Ejercicio de prueba " + System.nanoTime())
                .grupoMuscular(GrupoMuscular.ESPALDA)
                .patologiasContraindicadas(etiqueta)
                .build());
    }

    @Test
    void unCertificadoRechazadoNoTapaLasPatologiasDelVigente() {
        Usuario socio = socio();
        aptoCon(socio, 200, EstadoLegalCertificado.VIGENTE, "Hernia de disco L4-L5");
        // Uno más nuevo (vence después), sin patologías, que se rechazó: por ejemplo, era de otra persona
        aptoCon(socio, 300, EstadoLegalCertificado.RECHAZADO, null);
        Ejercicio pesoMuerto = ejercicioContraindicadoPara("LUMBAR");

        assertThat(rutinas.validarEjercicioContraindicado(socio.getIdUsuario(), pesoMuerto.getIdEjercicio()))
                .containsExactly("HERNIA DE DISCO L4-L5");
        assertThat(rutinas.ejerciciosAEvitar(socio.getIdUsuario()).patologias()).isEqualTo("Hernia de disco L4-L5");
    }

    @Test
    void lasPatologiasDeUnCertificadoRechazadoNoCuentan() {
        Usuario socio = socio();
        aptoCon(socio, 300, EstadoLegalCertificado.RECHAZADO, "Hernia de disco L4-L5");
        Ejercicio pesoMuerto = ejercicioContraindicadoPara("LUMBAR");

        assertThat(rutinas.validarEjercicioContraindicado(socio.getIdUsuario(), pesoMuerto.getIdEjercicio())).isEmpty();
    }

    // ---- Gestión del personal ----

    @Test
    void unAdminNoPuedeDesactivarSuPropiaCuenta() throws Exception {
        Usuario admin = usuario(Rol.ADMIN);
        mvc.perform(delete("/api/usuarios/" + admin.getIdUsuario()).header("Authorization", token(admin)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("tu propia cuenta")));
        assertThat(usuarioRepository.findById(admin.getIdUsuario())).get()
                .extracting(Usuario::getEstado).isEqualTo(EstadoUsuario.ACTIVO);
    }

    @Test
    void unAdminDesactivaAOtroDelPersonalPeroNoAUnSocioDesdeAhi() throws Exception {
        String admin = token(usuario(Rol.ADMIN));
        Usuario recepcion = usuario(Rol.RECEPCION);
        mvc.perform(delete("/api/usuarios/" + recepcion.getIdUsuario()).header("Authorization", admin))
                .andExpect(status().isOk());
        assertThat(usuarioRepository.findById(recepcion.getIdUsuario())).get()
                .extracting(Usuario::getEstado).isEqualTo(EstadoUsuario.INACTIVO);

        mvc.perform(delete("/api/usuarios/" + socio().getIdUsuario()).header("Authorization", admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("desde su ficha")));
    }

    @Test
    void laContrasenaInicialDelPersonalCumpleLaReglaDeContrasenas() throws Exception {
        String admin = token(usuario(Rol.ADMIN));
        String alta = "{\"dni\":\"82999001\",\"nombreCompleto\":\"Persona Nueva\",\"email\":\"nueva.persona@test.summit\","
                + "\"rol\":\"RECEPCION\",\"password\":\"%s\"}";
        // 8 caracteres pero sin números
        mvc.perform(post("/api/usuarios").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content(alta.formatted("solotexto")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/usuarios").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content(alta.formatted("Temporal2026")))
                .andExpect(status().isCreated());
    }

    @Test
    void alEditarAAlguienDelPersonalElEmailNoPuedeRepetirseNiSeTocaElRol() throws Exception {
        String admin = token(usuario(Rol.ADMIN));
        Usuario recepcion = usuario(Rol.RECEPCION);
        Usuario otro = usuario(Rol.PROFESOR);
        String url = "/api/usuarios/" + recepcion.getIdUsuario();

        mvc.perform(put(url).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + otro.getEmail() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("ya se encuentra registrado")));
        mvc.perform(put(url).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"no-es-un-email\"}"))
                .andExpect(status().isBadRequest());
        // Un dato que no es de los editables (el rol) se ignora
        mvc.perform(put(url).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombreCompleto\":\"Nombre Corregido\",\"rol\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nombreCompleto").value("Nombre Corregido"))
                .andExpect(jsonPath("$.rol").value("RECEPCION"));
    }
}
