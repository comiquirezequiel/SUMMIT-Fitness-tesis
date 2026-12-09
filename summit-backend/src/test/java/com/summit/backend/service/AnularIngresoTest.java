package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.CheckInResponse;
import com.summit.backend.model.*;
import com.summit.backend.repository.PlantillaFacialRepository;
import com.summit.backend.service.facial.CifradoFacial;
import com.summit.backend.service.facial.ReconocimientoFacialService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.DayOfWeek;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fase 3 del ingreso facial: anular un ingreso (la cámara reconoció mal a la persona) y las reglas de días por semana
 * que pidió el gimnasio: varios ingresos el mismo día, días distintos y no cantidad de ingresos.
 */
class AnularIngresoTest extends PruebaIntegracion {

    @Autowired AsistenciaService asistencia;
    @Autowired ReconocimientoFacialService facial;
    @Autowired PlantillaFacialRepository plantillas;
    @Autowired DashboardService tablero;

    private static String vector(int i) {
        ByteBuffer b = ByteBuffer.allocate(CifradoFacial.BYTES_VECTOR).order(ByteOrder.LITTLE_ENDIAN);
        for (int k = 0; k < CifradoFacial.DIMENSION; k++) {
            b.putFloat(k == i ? 1f : 0f);
        }
        return Base64.getEncoder().encodeToString(b.array());
    }

    private Usuario socioConPlan(Integer vecesPorSemana) {
        Usuario socio = socio();
        membresia(socio, plan(10000, vecesPorSemana), hoy().plusDays(20));
        apto(socio, hoy().plusDays(200), EstadoLegalCertificado.VIGENTE);
        return socio;
    }

    // --- Días por semana ---

    @Test
    void variosIngresosElMismoDiaSePermitenYCuentanUnSoloDia() {
        Usuario socio = socioConPlan(1);
        assertThat(asistencia.verificarAccesoMolinete(socio.getDni()).isPermitido()).isTrue();
        CheckInResponse otraVez = asistencia.verificarAccesoMolinete(socio.getDni());
        assertThat(otraVez.isPermitido()).isTrue();
        assertThat(otraVez.getDiasSemanaUsados()).isEqualTo(1);
        assertThat(asistencia.evaluarAcceso(socio).diasConIngreso()).containsExactly(hoy());
    }

    @Test
    void conUnPlanDeTresDiasElCuartoDiaDistintoSeRechaza() {
        // Hacen falta tres días anteriores en la misma semana (de lunes a hoy)
        assumeTrue(hoy().getDayOfWeek().getValue() >= DayOfWeek.THURSDAY.getValue(),
                "antes del jueves no hay tres días anteriores en la semana");
        Usuario socio = socioConPlan(3);
        for (int i = 1; i <= 3; i++) {
            ingreso(socio, hoy().minusDays(i).atTime(10, 0));
            ingreso(socio, hoy().minusDays(i).atTime(19, 0)); // dos veces el mismo día: sigue siendo un día
        }
        CheckInResponse ficha = asistencia.verificarAccesoMolinete(socio.getDni());
        assertThat(ficha.isPermitido()).isFalse();
        assertThat(ficha.getResultado()).isEqualTo(ResultadoAsistencia.DENEGADO_LIMITE_SEMANAL.name());
        assertThat(ficha.getFaltas()).anyMatch(f -> f.contains("3 de 3"));
    }

    // --- Anular ---

    @Test
    void unIngresoAnuladoNoCuentaComoDiaUsado() {
        Usuario socio = socioConPlan(1);
        Usuario recepcion = usuario(Rol.RECEPCION);
        CheckInResponse ficha = asistencia.verificarAccesoMolinete(socio.getDni());
        assertThat(asistencia.evaluarAcceso(socio).diasConIngreso()).contains(hoy());

        AsistenciaService.AnulacionDTO anulacion = asistencia.anularIngreso(ficha.getIdLog(), null, recepcion.getEmail());

        assertThat(anulacion.nombre()).isEqualTo(socio.getNombreCompleto());
        assertThat(asistencia.evaluarAcceso(socio).diasConIngreso()).isEmpty();
        LogAsistencia log = logAsistenciaRepository.findById(ficha.getIdLog()).orElseThrow();
        assertThat(log.getResultado()).isEqualTo(ResultadoAsistencia.ANULADO);
        assertThat(log.getResultadoAnulado()).isEqualTo(ResultadoAsistencia.PERMITIDO);
        assertThat(log.nombreAnuladoPor()).isEqualTo(recepcion.getNombreCompleto());
        assertThat(log.getFechaAnulacion()).isNotNull();
    }

    @Test
    void anularUnReconocimientoFacialBorraSuLecturaYNoTocaElAlta() {
        Usuario socio = socioConPlan(null);
        facial.enrolar(socio.getDni(), List.of(vector(0), vector(1)), true);
        ReconocimientoFacialService.IngresoFacialDTO ingreso = facial.ingreso(socio.getIdUsuario(), 0.8, vector(5));
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(socio.getIdUsuario(), TipoPlantillaFacial.RECIENTE)).isEqualTo(1);
        String version = facial.version();

        AsistenciaService.AnulacionDTO anulacion = asistencia.anularIngreso(ingreso.ficha().getIdLog(), "Era el hermano",
                usuario(Rol.RECEPCION).getEmail());

        assertThat(anulacion.lecturaFacialBorrada()).isTrue();
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(socio.getIdUsuario(), TipoPlantillaFacial.RECIENTE)).isZero();
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(socio.getIdUsuario(), TipoPlantillaFacial.ALTA)).isEqualTo(2);
        assertThat(facial.version()).isNotEqualTo(version); // la cámara recarga sin esa lectura
        assertThat(logAsistenciaRepository.findById(ingreso.ficha().getIdLog()).orElseThrow().getMotivoAnulacion())
                .isEqualTo("Era el hermano");
    }

    @Test
    void soloSeAnulanIngresosDeHoyDeSociosYUnaSolaVez() {
        Usuario socio = socioConPlan(null);
        String recepcion = usuario(Rol.RECEPCION).getEmail();
        ingreso(socio, hoy().minusDays(1).atTime(10, 0));
        Long deAyer = logAsistenciaRepository.findByUsuarioIdUsuarioOrderByFechaHoraDesc(socio.getIdUsuario()).get(0).getIdLog();
        assertThatThrownBy(() -> asistencia.anularIngreso(deAyer, null, recepcion))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("de hoy");

        Long hoy = asistencia.verificarAccesoMolinete(socio.getDni()).getIdLog();
        asistencia.anularIngreso(hoy, null, recepcion);
        assertThatThrownBy(() -> asistencia.anularIngreso(hoy, null, recepcion))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ya estaba anulado");

        Usuario profesor = usuario(Rol.PROFESOR);
        Long pasoDelPersonal = asistencia.verificarAccesoMolinete(profesor.getDni()).getIdLog();
        if (pasoDelPersonal != null) {
            assertThatThrownBy(() -> asistencia.anularIngreso(pasoDelPersonal, null, recepcion))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void unIntentoAnuladoNoSeReusaAlVerificarDeNuevo() {
        Usuario socio = socio();
        membresia(socio, plan(10000, null), hoy().minusDays(10)); // cuota vencida: intento denegado
        apto(socio, hoy().plusDays(100), EstadoLegalCertificado.VIGENTE);
        Long denegado = asistencia.verificarAccesoMolinete(socio.getDni()).getIdLog();
        asistencia.anularIngreso(denegado, null, usuario(Rol.RECEPCION).getEmail());

        Long nuevo = asistencia.verificarAccesoMolinete(socio.getDni(), denegado).getIdLog();

        assertThat(nuevo).isNotEqualTo(denegado);
        assertThat(logAsistenciaRepository.findById(denegado).orElseThrow().getResultado())
                .isEqualTo(ResultadoAsistencia.ANULADO);
    }

    @Test
    void elTableroNoCuentaLosAnuladosNiLosMuestraEnLaActividad() {
        long antes = tablero.resumen().ingresosHoy();
        Usuario socio = socioConPlan(null);
        Long idLog = asistencia.verificarAccesoMolinete(socio.getDni()).getIdLog();
        assertThat(tablero.resumen().ingresosHoy()).isEqualTo(antes + 1);

        asistencia.anularIngreso(idLog, null, usuario(Rol.RECEPCION).getEmail());

        assertThat(tablero.resumen().ingresosHoy()).isEqualTo(antes);
        // Desaparece de la actividad de hoy (en la ficha del socio queda, con quién lo anuló)
        assertThat(tablero.ingresosDeHoy()).noneSatisfy(i -> assertThat(i.idLog()).isEqualTo(idLog));
        assertThat(asistencia.historial(socio.getIdUsuario())).anySatisfy(l -> {
            assertThat(l.getIdLog()).isEqualTo(idLog);
            assertThat(l.getResultado()).isEqualTo(ResultadoAsistencia.ANULADO);
        });
    }

    @Test
    void recepcionAnulaPorLaApiYElProfesorNo() throws Exception {
        Usuario socio = socioConPlan(null);
        Long idLog = asistencia.verificarAccesoMolinete(socio.getDni()).getIdLog();
        mvc.perform(post("/api/asistencia/ingresos/" + idLog + "/anular").header("Authorization", token(usuario(Rol.PROFESOR)))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/asistencia/ingresos/" + idLog + "/anular").header("Authorization", token(usuario(Rol.RECEPCION)))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nombre").value(socio.getNombreCompleto()));
    }
}
