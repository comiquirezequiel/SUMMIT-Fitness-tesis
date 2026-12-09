package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.CheckInResponse;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.LogAsistencia;
import com.summit.backend.model.MetodoIngreso;
import com.summit.backend.model.ResultadoAsistencia;
import com.summit.backend.model.Rol;
import com.summit.backend.model.TipoEventoAsistencia;
import com.summit.backend.model.TipoPlantillaFacial;
import com.summit.backend.model.TurnoPersonal;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.ConsentimientoBiometricoRepository;
import com.summit.backend.repository.PlantillaFacialRepository;
import com.summit.backend.repository.TurnoPersonalRepository;
import com.summit.backend.service.facial.CifradoFacial;
import com.summit.backend.service.facial.EventosFaciales;
import com.summit.backend.service.facial.PedidosCamara;
import com.summit.backend.service.facial.ReconocimientoFacialService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Los profesores por la cara: el alta la hace el administrador, cada paso es la entrada o la salida de su turno (como con
 * el DNI), recepción puede deshacer un paso mal reconocido y sus datos se borran al desactivarlo.
 */
class IngresoFacialProfesoresTest extends PruebaIntegracion {

    @Autowired ReconocimientoFacialService facial;
    @Autowired AsistenciaService asistencia;
    @Autowired AsistenciaPersonalService asistenciaPersonal;
    @Autowired UsuarioService usuarios;
    @Autowired EventosFaciales eventos;
    @Autowired AvisosIngreso avisos;
    @Autowired PedidosCamara pedidos;
    @Autowired PlantillaFacialRepository plantillas;
    @Autowired TurnoPersonalRepository turnos;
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

    /** Un profesor con el alta facial hecha por un administrador, como desde el panel. */
    private Usuario profesorEnrolado() {
        Usuario profesor = usuario(Rol.PROFESOR);
        ultimo = facial.pedirAlta(profesor.getIdUsuario(), true, true, usuario(Rol.ADMIN).getEmail()).id();
        pedidos.tomarPendiente();
        facial.completarAlta(ultimo, List.of(vector(0), vector(1)), Base64.getEncoder().encodeToString(new byte[]{1, 2}), null);
        return profesor;
    }

    private TurnoPersonal ultimoTurno(Usuario persona) {
        return turnos.findFirstByUsuarioIdUsuarioAndAnuladoFalseOrderByEntradaDescIdTurnoDesc(persona.getIdUsuario())
                .orElse(null);
    }

    /** Su último paso fue hace tantos minutos: así el próximo no es "la cámara lo volvió a ver enseguida". */
    private void haceMinutos(Usuario persona, int minutos) {
        TurnoPersonal turno = ultimoTurno(persona);
        LogAsistencia paso = turno.getSalida() != null ? turno.getLogSalida() : turno.getLogEntrada();
        paso.setFechaHora(paso.getFechaHora().minusMinutes(minutos));
        logAsistenciaRepository.save(paso);
        if (turno.getSalida() != null) {
            turno.setSalida(turno.getSalida().minusMinutes(minutos));
        }
        turno.setEntrada(turno.getEntrada().minusMinutes(minutos));
        turnos.save(turno);
    }

    @Test
    void elAltaDelProfesorLaHaceElAdministradorDesdeElPanel() throws Exception {
        Usuario profesor = usuario(Rol.PROFESOR);
        String ruta = "/api/facial/socios/" + profesor.getIdUsuario();
        String cuerpo = "{\"consentimiento\":true,\"usarComoFoto\":true}";
        mvc.perform(post(ruta + "/alta").header("Authorization", token(usuario(Rol.RECEPCION)))
                .contentType(MediaType.APPLICATION_JSON).content(cuerpo)).andExpect(status().isForbidden());
        // Por la PC de la cámara (enrolar.py) tampoco: la usa recepción
        assertThatThrownBy(() -> facial.enrolar(profesor.getDni(), List.of(vector(0)), true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("administrador");
        assertThat(plantillas.existsByUsuarioIdUsuario(profesor.getIdUsuario())).isFalse();

        Usuario admin = usuario(Rol.ADMIN);
        String respuesta = mvc.perform(post(ruta + "/alta").header("Authorization", token(admin))
                        .contentType(MediaType.APPLICATION_JSON).content(cuerpo))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        ultimo = respuesta.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        pedidos.tomarPendiente();
        // El personal no tiene foto: aunque se pida, la captura no se guarda
        facial.completarAlta(ultimo, List.of(vector(0), vector(1)), Base64.getEncoder().encodeToString(new byte[]{1, 2}), null);
        assertThat(pedidos.ver(ultimo).resultado()).contains("2 capturas").doesNotContain("foto");

        ReconocimientoFacialService.EstadoSocioDTO estado = facial.estadoSocio(profesor.getIdUsuario());
        assertThat(estado.enrolado()).isTrue();
        assertThat(estado.consentimientoRegistradoPor()).isEqualTo(admin.getNombreCompleto());
        assertThat(facial.galeria().socios()).anySatisfy(s -> assertThat(s.idUsuario()).isEqualTo(profesor.getIdUsuario()));

        mvc.perform(delete(ruta).header("Authorization", token(usuario(Rol.RECEPCION)))).andExpect(status().isForbidden());
        mvc.perform(delete(ruta).header("Authorization", token(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.borrados").value(2));
    }

    @Test
    void recepcionYLosAdministradoresSiguenConElDni() {
        String admin = usuario(Rol.ADMIN).getEmail();
        for (Rol rol : List.of(Rol.RECEPCION, Rol.ADMIN)) {
            assertThatThrownBy(() -> facial.pedirAlta(usuario(rol).getIdUsuario(), true, false, admin))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("socios y los profesores");
        }
    }

    @Test
    void cadaPasoPorLaCamaraEsSuEntradaOSuSalida() {
        Usuario profesor = profesorEnrolado();
        long seq = eventos.desde(-1).seq();

        CheckInResponse entrada = facial.ingreso(profesor.getIdUsuario(), 0.83, vector(5)).ficha();
        assertThat(entrada.getFichada()).isEqualTo("ENTRADA");
        assertThat(entrada.isPermitido()).isTrue();
        assertThat(entrada.getMetodo()).isEqualTo("FACIAL");
        LogAsistencia log = logAsistenciaRepository.findById(entrada.getIdLog()).orElseThrow();
        assertThat(log.getTipoEvento()).isEqualTo(TipoEventoAsistencia.INGRESO_MOLINETE);
        assertThat(log.getMetodo()).isEqualTo(MetodoIngreso.FACIAL);
        assertThat(log.getPuntajeFacial()).isEqualTo(0.83);
        assertThat(ultimoTurno(profesor).getSalida()).isNull();
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(profesor.getIdUsuario(), TipoPlantillaFacial.RECIENTE)).isEqualTo(1);
        assertThat(eventos.desde(seq).eventos()).singleElement()
                .satisfies(e -> assertThat(((CheckInResponse) e.datos()).getFichada()).isEqualTo("ENTRADA"));

        haceMinutos(profesor, 180);
        CheckInResponse salida = facial.ingreso(profesor.getIdUsuario(), 0.8, null).ficha();
        assertThat(salida.getFichada()).isEqualTo("SALIDA");
        assertThat(salida.getMinutosTrabajados()).isEqualTo(180);
        assertThat(logAsistenciaRepository.findById(salida.getIdLog()).orElseThrow().getTipoEvento())
                .isEqualTo(TipoEventoAsistencia.CHECKOUT);
        assertThat(ultimoTurno(profesor).getSalida()).isNotNull();
        assertThat(avisos.desde(0).avisos()).anySatisfy(a -> {
            assertThat(a.idLog()).isEqualTo(salida.getIdLog());
            assertThat(a.tipo()).isEqualTo(AvisosIngreso.PERSONAL);
            assertThat(a.metodo()).isEqualTo("FACIAL");
            assertThat(a.detalle()).isEqualTo("Salida del personal");
        });
    }

    @Test
    void siLaCamaraLoVuelveAVerEnseguidaNoSeRegistraNiSeAvisa() {
        Usuario profesor = profesorEnrolado();
        facial.ingreso(profesor.getIdUsuario(), 0.8, null);
        long seq = eventos.desde(-1).seq();
        int registros = logAsistenciaRepository.findByUsuarioIdUsuarioOrderByFechaHoraDesc(profesor.getIdUsuario()).size();

        ReconocimientoFacialService.IngresoFacialDTO otraVez = facial.ingreso(profesor.getIdUsuario(), 0.8, vector(6));
        assertThat(otraVez.ficha().isFichadaRepetida()).isTrue();
        assertThat(otraVez.guardadaEnGaleria()).isFalse();
        assertThat(eventos.desde(seq).eventos()).isEmpty();
        assertThat(logAsistenciaRepository.findByUsuarioIdUsuarioOrderByFechaHoraDesc(profesor.getIdUsuario()))
                .hasSize(registros);
    }

    @Test
    void elDniYLaCaraSonElMismoTurno() {
        Usuario profesor = profesorEnrolado();
        assertThat(asistencia.verificarAccesoMolinete(profesor.getDni()).getFichada()).isEqualTo("ENTRADA");
        haceMinutos(profesor, 60);
        assertThat(facial.ingreso(profesor.getIdUsuario(), 0.8, null).ficha().getFichada()).isEqualTo("SALIDA");
    }

    @Test
    void recepcionDeshaceUnaEntradaMalReconocida() throws Exception {
        Usuario profesor = profesorEnrolado();
        Long idLog = facial.ingreso(profesor.getIdUsuario(), 0.6, vector(7)).ficha().getIdLog();
        Long idTurno = ultimoTurno(profesor).getIdTurno();
        eventos.tomarOlvidados();

        mvc.perform(post("/api/asistencia/ingresos/" + idLog + "/anular").header("Authorization", token(usuario(Rol.RECEPCION))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lecturaFacialBorrada").value(true));

        assertThat(turnos.findById(idTurno).orElseThrow().isAnulado()).isTrue();
        assertThat(logAsistenciaRepository.findById(idLog).orElseThrow().getResultado()).isEqualTo(ResultadoAsistencia.ANULADO);
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(profesor.getIdUsuario(), TipoPlantillaFacial.RECIENTE)).isZero();
        assertThat(eventos.tomarOlvidados()).containsExactly(profesor.getIdUsuario()); // la cámara lo puede volver a leer
        // Y su próximo paso es la entrada, no la salida de ese turno
        assertThat(facial.ingreso(profesor.getIdUsuario(), 0.8, null).ficha().getFichada()).isEqualTo("ENTRADA");
    }

    @Test
    void recepcionDeshaceUnaSalidaMalReconocidaYElTurnoSigue() {
        Usuario profesor = profesorEnrolado();
        facial.ingreso(profesor.getIdUsuario(), 0.8, null);
        haceMinutos(profesor, 90);
        Long idSalida = facial.ingreso(profesor.getIdUsuario(), 0.6, null).ficha().getIdLog();
        Usuario recepcion = usuario(Rol.RECEPCION);

        asistenciaPersonal.anularPasoDeCamara(idSalida, recepcion.getEmail());

        TurnoPersonal turno = ultimoTurno(profesor);
        assertThat(turno.getSalida()).isNull();
        assertThat(turno.getLogSalida()).isNull();
        assertThat(turno.isAnulado()).isFalse();
        assertThatThrownBy(() -> asistenciaPersonal.anularPasoDeCamara(idSalida, recepcion.getEmail()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ya estaba anulado");
    }

    @Test
    void soloSeDeshaceElUltimoPasoPorLaCamaraYEnElMomento() {
        Usuario profesor = profesorEnrolado();
        String recepcion = usuario(Rol.RECEPCION).getEmail();
        Long porDni = asistencia.verificarAccesoMolinete(profesor.getDni()).getIdLog();
        assertThatThrownBy(() -> asistenciaPersonal.anularPasoDeCamara(porDni, recepcion))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Asistencia del personal");

        haceMinutos(profesor, 30);
        Long salida = facial.ingreso(profesor.getIdUsuario(), 0.8, null).ficha().getIdLog();
        haceMinutos(profesor, 10);
        facial.ingreso(profesor.getIdUsuario(), 0.8, null); // volvió a entrar
        assertThatThrownBy(() -> asistenciaPersonal.anularPasoDeCamara(salida, recepcion))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("otro paso");

        Long entrada = ultimoTurno(profesor).getLogEntrada().getIdLog();
        haceMinutos(profesor, 20);
        assertThatThrownBy(() -> asistenciaPersonal.anularPasoDeCamara(entrada, recepcion))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("minutos");
    }

    @Test
    void siElAdminAnulaElTurnoLaCamaraNoAprendeDeEsaLectura() {
        Usuario profesor = profesorEnrolado();
        facial.ingreso(profesor.getIdUsuario(), 0.6, vector(8));
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(profesor.getIdUsuario(), TipoPlantillaFacial.RECIENTE)).isEqualTo(1);
        asistenciaPersonal.anularTurno(ultimoTurno(profesor).getIdTurno(), "No era el profesor", usuario(Rol.ADMIN).getEmail());
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(profesor.getIdUsuario(), TipoPlantillaFacial.RECIENTE)).isZero();
    }

    @Test
    void alDesactivarAlProfesorSeBorranSusDatosFaciales() {
        Usuario profesor = profesorEnrolado();
        Usuario admin = usuario(Rol.ADMIN);
        usuarios.desactivar(profesor.getIdUsuario(), admin.getEmail());
        assertThat(usuarioRepository.findById(profesor.getIdUsuario()).orElseThrow().getEstado()).isEqualTo(EstadoUsuario.INACTIVO);
        assertThat(plantillas.existsByUsuarioIdUsuario(profesor.getIdUsuario())).isFalse();
        assertThat(consentimientos.findByUsuarioIdUsuarioAndFechaRetiroIsNull(profesor.getIdUsuario())).isEmpty();
        assertThatThrownBy(() -> facial.ingreso(profesor.getIdUsuario(), 0.8, null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> facial.pedirAlta(profesor.getIdUsuario(), true, false, admin.getEmail()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("desactivada");
    }
}
