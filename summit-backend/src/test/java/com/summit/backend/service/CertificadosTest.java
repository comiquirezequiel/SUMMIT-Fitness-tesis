package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.AptoPendienteDTO;
import com.summit.backend.dto.CheckInResponse;
import com.summit.backend.model.CertificadoMedico;
import com.summit.backend.model.EstadoLegalCertificado;
import com.summit.backend.model.ResultadoAsistencia;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Certificados médicos (CertificadoMedicoService): valen 365 días desde la emisión (Ley 5397), no se cargan con fecha
 * futura ni vencidos, y uno rechazado deja de habilitar el ingreso. Uno pendiente de revisión sí lo habilita, y lo
 * resuelven el profesor, recepción o el admin.
 */
class CertificadosTest extends PruebaIntegracion {

    @Autowired CertificadoMedicoService certificados;
    @Autowired AsistenciaService asistencia;

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("archivo", "apto.pdf", "application/pdf",
                "%PDF-1.4\n% certificado de prueba\n".getBytes(StandardCharsets.US_ASCII));
    }

    private Usuario socioConCuota() {
        Usuario socio = socio();
        membresia(socio, plan(10000, null), hoy().plusDays(30));
        return socio;
    }

    @Test
    void vale365DiasDesdeLaEmision() {
        Usuario socio = socioConCuota();
        CertificadoMedico apto = certificados.registrarCertificado(socio.getIdUsuario(), pdf(), hoy().minusDays(10), null, null);
        assertThat(apto.getFechaVencimiento()).isEqualTo(hoy().minusDays(10).plusDays(365));
        assertThat(apto.getEstadoLegal()).isEqualTo(EstadoLegalCertificado.VIGENTE);
        assertThat(asistencia.evaluarAcceso(socio).permitido()).isTrue();
    }

    @Test
    void noSeCargaConFechaFuturaNiVencido() {
        Usuario socio = socioConCuota();
        assertThatThrownBy(() -> certificados.registrarCertificado(socio.getIdUsuario(), pdf(), hoy().plusDays(1), null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("futura");
        assertThatThrownBy(() -> certificados.registrarCertificado(socio.getIdUsuario(), pdf(), hoy().minusDays(400), null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("vencido");
    }

    @Test
    void unoRechazadoNoHabilitaElIngreso() {
        Usuario socio = socioConCuota();
        CertificadoMedico apto = certificados.registrarCertificado(socio.getIdUsuario(), pdf(), hoy().minusDays(10), null, null);
        assertThatThrownBy(() -> certificados.cambiarEstado(socio.getIdUsuario(), apto.getIdCertificado(),
                EstadoLegalCertificado.RECHAZADO, "no", null)).isInstanceOf(IllegalArgumentException.class);

        certificados.cambiarEstado(socio.getIdUsuario(), apto.getIdCertificado(), EstadoLegalCertificado.RECHAZADO,
                "La firma no coincide con la del médico", null);
        assertThat(asistencia.evaluarAcceso(socio).resultado()).isEqualTo(ResultadoAsistencia.DENEGADO_CERTIFICADO_MEDICO);
    }

    // ---- Pendiente de revisión: recepción lo deja para que lo lea un profesor ----

    private CertificadoMedico pendiente(Usuario socio, Usuario recepcion) {
        return certificados.registrarCertificado(socio.getIdUsuario(), pdf(), hoy().minusDays(10), "Hipertensión",
                "Apto con controles de presión", true, recepcion.getEmail());
    }

    private String urlEstado(Usuario socio, CertificadoMedico apto) {
        return "/api/socios/" + socio.getIdUsuario() + "/certificados/" + apto.getIdCertificado() + "/estado";
    }

    @Test
    void unoPendienteDeRevisionHabilitaElIngreso() {
        Usuario recepcion = usuario(Rol.RECEPCION);
        Usuario socio = socioConCuota();
        CertificadoMedico apto = pendiente(socio, recepcion);
        assertThat(apto.getEstadoLegal()).isEqualTo(EstadoLegalCertificado.PENDIENTE_REVISION);
        assertThat(apto.nombreRevisadoPor()).isEqualTo(recepcion.getNombreCompleto());

        CheckInResponse ficha = asistencia.verificarAccesoMolinete(socio.getDni());
        assertThat(ficha.isPermitido()).isTrue();
        assertThat(ficha.getAvisos()).anyMatch(a -> a.contains("pendiente de revisión"));
        assertThat(certificados.pendientesDeRevision()).extracting(AptoPendienteDTO::idSocio).contains(socio.getIdUsuario());
    }

    @Test
    void elProfesorApruebaORechazaUnoPendiente() {
        Usuario recepcion = usuario(Rol.RECEPCION);
        Usuario profesor = usuario(Rol.PROFESOR);
        Usuario socio = socioConCuota();
        CertificadoMedico apto = pendiente(socio, recepcion);

        CertificadoMedico aprobado = certificados.cambiarEstado(socio.getIdUsuario(), apto.getIdCertificado(),
                EstadoLegalCertificado.VIGENTE, null, profesor.getEmail());
        assertThat(aprobado.getEstadoLegal()).isEqualTo(EstadoLegalCertificado.VIGENTE);
        assertThat(aprobado.nombreRevisadoPor()).isEqualTo(profesor.getNombreCompleto());
        assertThat(certificados.cantidadPendientesDeRevision()).isZero();

        // Recepción lo vuelve a dejar pendiente y esta vez el profesor lo rechaza: deja de habilitar el ingreso
        certificados.cambiarEstado(socio.getIdUsuario(), apto.getIdCertificado(),
                EstadoLegalCertificado.PENDIENTE_REVISION, null, recepcion.getEmail());
        assertThat(asistencia.evaluarAcceso(socio).permitido()).isTrue();
        certificados.cambiarEstado(socio.getIdUsuario(), apto.getIdCertificado(),
                EstadoLegalCertificado.RECHAZADO, "No tiene la firma del médico", profesor.getEmail());
        assertThat(asistencia.evaluarAcceso(socio).resultado()).isEqualTo(ResultadoAsistencia.DENEGADO_CERTIFICADO_MEDICO);
    }

    @Test
    void recepcionTambienDecideUnoPendiente() {
        Usuario recepcion = usuario(Rol.RECEPCION);
        Usuario socio = socioConCuota();
        CertificadoMedico apto = pendiente(socio, recepcion);
        assertThat(certificados.cambiarEstado(socio.getIdUsuario(), apto.getIdCertificado(),
                EstadoLegalCertificado.VIGENTE, null, recepcion.getEmail()).getEstadoLegal())
                .isEqualTo(EstadoLegalCertificado.VIGENTE);
    }

    @Test
    void elProfesorNoDejaPendienteNiCargaCertificados() throws Exception {
        Usuario profesor = usuario(Rol.PROFESOR);
        Usuario socio = socioConCuota();
        CertificadoMedico apto = certificados.registrarCertificado(socio.getIdUsuario(), pdf(), hoy().minusDays(10), null, null);

        assertThatThrownBy(() -> certificados.cambiarEstado(socio.getIdUsuario(), apto.getIdCertificado(),
                EstadoLegalCertificado.PENDIENTE_REVISION, null, profesor.getEmail()))
                .isInstanceOf(AccessDeniedException.class);
        mvc.perform(patch(urlEstado(socio, apto)).header(HttpHeaders.AUTHORIZATION, token(profesor))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"estado\":\"PENDIENTE_REVISION\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/api/socios/" + socio.getIdUsuario() + "/certificados").file(pdf())
                        .param("fechaEmision", hoy().minusDays(5).toString())
                        .header(HttpHeaders.AUTHORIZATION, token(profesor)))
                .andExpect(status().isForbidden());
    }

    @Test
    void elProfesorRevisaLosPendientesPorLaApi() throws Exception {
        Usuario recepcion = usuario(Rol.RECEPCION);
        Usuario profesor = usuario(Rol.PROFESOR);
        Usuario socio = socioConCuota();
        CertificadoMedico apto = pendiente(socio, recepcion);
        String url = "/api/socios/" + socio.getIdUsuario() + "/certificados/" + apto.getIdCertificado();

        mvc.perform(get("/api/certificados/pendientes").header(HttpHeaders.AUTHORIZATION, token(profesor)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].idSocio", hasItem(socio.getIdUsuario().intValue())))
                .andExpect(jsonPath("$[*].certificado.estadoLegal", hasItem("PENDIENTE_REVISION")));
        mvc.perform(get("/api/certificados/pendientes/cantidad").header(HttpHeaders.AUTHORIZATION, token(profesor)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendientes").value(1));

        // Corrige lo que había propuesto la IA y lo aprueba
        mvc.perform(patch(url).header(HttpHeaders.AUTHORIZATION, token(profesor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"observacionesPatologias\":\"Hipertensión, Asma\",\"resumenIa\":\"Apto con controles\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.observacionesPatologias").value("Hipertensión, Asma"));
        mvc.perform(patch(urlEstado(socio, apto)).header(HttpHeaders.AUTHORIZATION, token(profesor))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"estado\":\"VIGENTE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoLegal").value("VIGENTE"))
                .andExpect(jsonPath("$.revisadoPorNombre").value(profesor.getNombreCompleto()));
    }

    @Test
    void unoPendienteQueLlegaASuVencimientoQuedaVencido() {
        Usuario socio = socioConCuota();
        CertificadoMedico apto = apto(socio, hoy().minusDays(1), EstadoLegalCertificado.PENDIENTE_REVISION);
        certificados.procesarCertificadosVencidos();
        assertThat(certificadoMedicoRepository.findById(apto.getIdCertificado())).get()
                .satisfies(c -> assertThat(c.getEstadoLegal()).isEqualTo(EstadoLegalCertificado.VENCIDO));
        assertThat(certificados.cantidadPendientesDeRevision()).isZero();
    }
}
