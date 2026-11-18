package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.RutinaDTO;
import com.summit.backend.dto.RutinaEjercicioDTO;
import com.summit.backend.dto.RutinaEjercicioRequestDTO;
import com.summit.backend.dto.RutinaRequestDTO;
import com.summit.backend.model.Clase;
import com.summit.backend.model.ClaseHorario;
import com.summit.backend.model.Congelamiento;
import com.summit.backend.model.EstadoLegalCertificado;
import com.summit.backend.model.Ejercicio;
import com.summit.backend.model.GrupoMuscular;
import com.summit.backend.model.MotivoCongelamiento;
import com.summit.backend.model.Plan;
import com.summit.backend.model.ReservaClase;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Suscripcion;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.ClaseHorarioRepository;
import com.summit.backend.repository.ClaseRepository;
import com.summit.backend.repository.CongelamientoRepository;
import com.summit.backend.repository.EjercicioRepository;
import com.summit.backend.service.ocr.ParserCertificado;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Lo que había quedado sin test en las fases 2 y 3 de la auditoría integral: las reglas de las reservas, el rastro de
 * un ejercicio contraindicado que se agrega igual, la comparación entre la hoja de un PDF y su capa de texto, y los
 * cambios del débito automático.
 */
class AuditoriaPendientesTest extends PruebaIntegracion {

    @Autowired ReservaService reservas;
    @Autowired ClaseRepository clases;
    @Autowired ClaseHorarioRepository horarios;
    @Autowired CongelamientoRepository congelamientos;
    @Autowired RutinaService rutinas;
    @Autowired EjercicioRepository ejercicios;
    @Autowired PagoService pagos;

    // ---- Reservas ----

    // Una clase con un horario el mismo día de la semana que dentro de una semana
    private ClaseHorario horario(int capacidad) {
        Clase clase = clases.save(Clase.builder().nombre("Clase de prueba " + System.nanoTime())
                .capacidadMaxima(capacidad).activa(true).build());
        return horarios.save(ClaseHorario.builder().clase(clase)
                .diaSemana(ClaseService.diaSemana(hoy().plusDays(7)))
                .horaInicio(LocalTime.of(10, 0)).horaFin(LocalTime.of(11, 0)).build());
    }

    @Test
    void unSocioAlDiaReservaYNoPasaElCupo() {
        ClaseHorario horario = horario(1);
        LocalDate fecha = hoy().plusDays(7);
        Usuario primero = socioAlDia();
        ReservaClase reserva = reservas.reservar(primero.getIdUsuario(), horario.getIdHorario(), fecha);
        assertThat(reserva.getIdReserva()).isNotNull();

        assertThatThrownBy(() -> reservas.reservar(socioAlDia().getIdUsuario(), horario.getIdHorario(), fecha))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("completa");
        assertThatThrownBy(() -> reservas.reservar(primero.getIdUsuario(), horario.getIdHorario(), fecha))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ya tiene una reserva");
    }

    @Test
    void conLaCuotaVencidaNoSePuedeReservar() {
        reglasDeAcceso(c -> {
            c.setRequerirMembresiaActiva(true);
            c.setDiasGraciaMembresia(0);
        });
        Usuario socio = socio();
        membresia(socio, plan(10000, null), hoy().minusDays(40));
        apto(socio, hoy().plusDays(200), EstadoLegalCertificado.VIGENTE);
        ClaseHorario horario = horario(10);

        assertThatThrownBy(() -> reservas.reservar(socio.getIdUsuario(), horario.getIdHorario(), hoy().plusDays(7)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cuota vencida");
    }

    @Test
    void conLaMembresiaCongeladaNoSePuedeReservar() {
        Usuario socio = socio();
        Suscripcion membresia = membresia(socio, plan(10000, null), hoy().plusDays(30));
        apto(socio, hoy().plusDays(200), EstadoLegalCertificado.VIGENTE);
        congelamientos.save(Congelamiento.builder().usuario(socio).suscripcion(membresia)
                .desde(hoy().minusDays(1)).hasta(hoy().plusDays(10)).motivo(MotivoCongelamiento.VACACIONES)
                .diasAplicados(12).build());
        ClaseHorario horario = horario(10);

        assertThatThrownBy(() -> reservas.reservar(socio.getIdUsuario(), horario.getIdHorario(), hoy().plusDays(7)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("congelada");
    }

    // ---- Rastro del "forzar" ----

    @Test
    void forzarUnEjercicioContraindicadoDejaQuienCuandoYQueRiesgos() {
        Usuario socio = socio();
        CertificadoMedicoServiceAyuda.aptoConPatologias(certificadoMedicoRepository,
                apto(socio, hoy().plusDays(200), EstadoLegalCertificado.VIGENTE), "Hernia de disco L4-L5");
        Usuario profesor = usuario(Rol.PROFESOR);
        Ejercicio pesoMuerto = ejercicios.save(Ejercicio.builder().nombre("Ejercicio forzado " + System.nanoTime())
                .grupoMuscular(GrupoMuscular.ESPALDA).patologiasContraindicadas("LUMBAR").build());
        RutinaRequestDTO alta = new RutinaRequestDTO();
        alta.setIdSocio(socio.getIdUsuario());
        alta.setNombre("Rutina de prueba");
        RutinaDTO rutina = rutinas.crear(alta, profesor.getEmail());
        RutinaEjercicioRequestDTO item = new RutinaEjercicioRequestDTO();
        item.setIdEjercicio(pesoMuerto.getIdEjercicio());
        item.setSeries(4);
        item.setRepeticiones(10);

        // Sin forzar: se rechaza con los riesgos
        assertThatThrownBy(() -> rutinas.agregarEjercicio(rutina.idRutina(), item, false, profesor.getEmail()))
                .isInstanceOf(RutinaService.RiesgoLesionException.class);
        // Forzándolo: queda constancia
        RutinaEjercicioDTO agregado = rutinas.agregarEjercicio(rutina.idRutina(), item, true, profesor.getEmail());
        assertThat(agregado.getForzadoPor()).isEqualTo(profesor.getNombreCompleto());
        assertThat(agregado.getFechaForzado()).isNotNull();
        assertThat(agregado.getRiesgosAlForzar()).containsIgnoringCase("hernia");

        // Uno sin contraindicación no deja rastro
        Ejercicio curl = ejercicios.save(Ejercicio.builder().nombre("Ejercicio libre " + System.nanoTime())
                .grupoMuscular(GrupoMuscular.BICEPS).build());
        RutinaEjercicioRequestDTO libre = new RutinaEjercicioRequestDTO();
        libre.setIdEjercicio(curl.getIdEjercicio());
        libre.setSeries(3);
        libre.setRepeticiones(12);
        assertThat(rutinas.agregarEjercicio(rutina.idRutina(), libre, true, profesor.getEmail()).getRiesgosAlForzar()).isNull();
    }

    // ---- PDF: lo que se ve contra la capa de texto ----

    private static ParserCertificado.DatosLeidos datos(Boolean apto, String dni, String fecha) {
        return new ParserCertificado.DatosLeidos("Juan Pérez", dni, "Dra. Gómez", "MP 1234", apto, fecha, List.of());
    }

    @Test
    void siLaHojaDiceOtraCosaQueElTextoDelPdfSeAvisa() {
        // El texto interno dice APTO y la hoja, NO APTO (texto blanco escondido)
        String aviso = AsistenteIaService.diferenciaConLoQueSeVe(datos(true, "30111222", "2026-10-01"),
                datos(false, "30.111.222", "2026-10-01"));
        assertThat(aviso).contains("NO APTO").doesNotContain("DNI").doesNotContain("fecha");
        assertThat(AsistenteIaService.diferenciaConLoQueSeVe(datos(true, "30111222", "2026-10-01"),
                datos(true, "30999888", "2026-09-01"))).contains("el DNI").contains("la fecha");
        // Si coinciden, o la hoja no se pudo leer, no hay aviso
        assertThat(AsistenteIaService.diferenciaConLoQueSeVe(datos(true, "30111222", "2026-10-01"),
                datos(true, "30111222", "2026-10-01"))).isNull();
        assertThat(AsistenteIaService.diferenciaConLoQueSeVe(datos(true, "30111222", "2026-10-01"), null)).isNull();
        assertThat(AsistenteIaService.diferenciaConLoQueSeVe(datos(true, null, null), datos(null, "1", "2026-01-01"))).isNull();
    }

    @Test
    void elAvisoDeLaCapaDeTextoPideRevision() {
        var lectura = com.summit.backend.dto.AnalisisCertificadoDTO.builder().advertencias(List.of()).build();
        var marcada = AsistenteIaService.conCalidad(lectura, false, "Lo que se ve no coincide");
        assertThat(marcada.revisionRecomendada()).isTrue();
        assertThat(marcada.advertencias()).containsExactly("Lo que se ve no coincide");
        assertThat(AsistenteIaService.conCalidad(lectura, false, null)).isSameAs(lectura);
    }

    // ---- Débito automático ----

    @Test
    void unReembolsoSeDetectaSoloSiElCobroSigueAprobadoYSinAnular() {
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        String idMp = "mp-prueba-" + System.nanoTime();
        assertThat(pagos.cobroAutomaticoSinAnular(idMp)).isFalse();

        pagos.registrarCobroAutomatico(socio, plan, BigDecimal.valueOf(10000), idMp, java.time.LocalDateTime.now());
        assertThat(pagos.cobroAutomaticoSinAnular(idMp)).isTrue();

        Long idPago = pagos.historialPorSocio(socio.getIdUsuario()).get(0).idPago();
        pagos.anularPago(idPago, "Mercado Pago lo reembolsó", usuario(Rol.ADMIN).getEmail());
        assertThat(pagos.cobroAutomaticoSinAnular(idMp)).isFalse();
    }

    @Test
    void elAvisoDeMontosNoActualizadosNombraALosSocios() {
        assertThat(new DebitoAutomaticoService.MontosActualizados(3, List.of()).aviso()).isNull();
        assertThat(new DebitoAutomaticoService.MontosActualizados(1, List.of("Ana Díaz", "Juan Pérez")).aviso())
                .contains("Ana Díaz, Juan Pérez").contains("precio anterior");
    }

    /** Ayuda local: deja patologías en un certificado ya guardado. */
    static final class CertificadoMedicoServiceAyuda {
        static void aptoConPatologias(com.summit.backend.repository.CertificadoMedicoRepository repo,
                                      com.summit.backend.model.CertificadoMedico apto, String patologias) {
            apto.setObservacionesPatologias(patologias);
            repo.save(apto);
        }
    }
}
