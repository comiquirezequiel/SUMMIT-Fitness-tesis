package com.summit.backend.service;

import com.summit.backend.dto.ReservaDTO;
import com.summit.backend.model.*;
import com.summit.backend.repository.ClaseHorarioRepository;
import com.summit.backend.repository.ReservaClaseRepository;
import com.summit.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Servicio de reservas de clases grupales.
 * Controla cupos disponibles, permite reservar/cancelar y registrar asistencia.
 */
@Service
@RequiredArgsConstructor
public class ReservaService {

    private final ReservaClaseRepository reservaClaseRepository;
    private final ClaseHorarioRepository claseHorarioRepository;
    private final UsuarioRepository usuarioRepository;
    private final CertificadoMedicoService certificadoMedicoService;
    private final AsistenciaService asistenciaService;

    /**
     * Reserva una plaza en una clase grupal.
     * Verifica fecha, cupo, que no esté reservada dos veces y el apto médico (Ley 5397).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReservaClase reservar(Long idUsuario, Long idHorario, LocalDate fechaClase) {
        Usuario socio = usuarioRepository.findById(idUsuario)
                .filter(u -> u.getRol() == Rol.SOCIO)
                .orElseThrow(() -> new NoSuchElementException("Socio no encontrado"));
        if (socio.getEstado() != EstadoUsuario.ACTIVO) {
            throw new IllegalArgumentException("El socio no está activo");
        }

        // Lo primero es bloquear el horario: una reserva simultánea para la misma clase espera acá y después, con
        // READ_COMMITTED, ve la que acaba de entrar (ni sobrecupo ni el mismo socio dos veces)
        ClaseHorario horario = claseHorarioRepository.findParaReservar(idHorario)
                .orElseThrow(() -> new NoSuchElementException("Horario no encontrado"));
        if (!Boolean.TRUE.equals(horario.getClase().getActiva())) {
            throw new IllegalArgumentException("La clase no está activa");
        }
        if (fechaClase.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("No se puede reservar una clase de una fecha pasada");
        }
        if (ClaseService.diaSemana(fechaClase) != horario.getDiaSemana()) {
            throw new IllegalArgumentException("La clase es los " + horario.getDiaSemana().name().toLowerCase()
                    + " y la fecha elegida no coincide");
        }
        if (reservaClaseRepository.existsBySocioIdUsuarioAndHorarioIdHorarioAndFechaClaseAndEstadoNot(
                idUsuario, idHorario, fechaClase, EstadoReserva.CANCELADA)) {
            throw new IllegalArgumentException("El socio ya tiene una reserva para esta clase");
        }
        if (!certificadoMedicoService.isAptoMedicoVigente(idUsuario)) {
            throw new IllegalArgumentException("El socio no tiene el apto médico vigente (Ley 5397)");
        }
        // Las mismas reglas que el ingreso: con la membresía congelada o la cuota vencida no ocupa un lugar
        AsistenciaService.EvaluacionAcceso acceso = asistenciaService.evaluarAcceso(socio);
        if (acceso.congelamiento() != null) {
            throw new IllegalArgumentException("El socio tiene la membresía congelada: no puede reservar hasta que termine");
        }
        if (acceso.cuota() != null && acceso.cuota().bloquea()) {
            throw new IllegalArgumentException(acceso.suscripcion() == null
                    ? "El socio no tiene una membresía activa" : "El socio tiene la cuota vencida");
        }

        // Verificar cupo disponible (excluir canceladas)
        long reservasActuales = reservaClaseRepository
                .countByHorarioIdHorarioAndFechaClaseAndEstadoNot(idHorario, fechaClase, EstadoReserva.CANCELADA);

        if (reservasActuales >= horario.getClase().getCapacidadMaxima()) {
            throw new IllegalArgumentException("La clase está completa. No hay cupos disponibles.");
        }

        ReservaClase reserva = ReservaClase.builder()
                .socio(socio)
                .horario(horario)
                .fechaClase(fechaClase)
                .estado(EstadoReserva.CONFIRMADA)
                .build();

        return reservaClaseRepository.save(reserva);
    }

    public ReservaClase buscar(Long idReserva) {
        return reservaClaseRepository.findById(idReserva)
                .orElseThrow(() -> new NoSuchElementException("Reserva no encontrada"));
    }

    /**
     * Cancela una reserva confirmada (soft cancel). Las ya marcadas como presente o ausente no se
     * cancelan, así una cancelación no borra el registro de inasistencias.
     */
    public void cancelar(Long idReserva) {
        ReservaClase reserva = buscar(idReserva);
        if (reserva.getEstado() != EstadoReserva.CONFIRMADA) {
            throw new IllegalArgumentException("Solo se pueden cancelar reservas confirmadas");
        }
        reserva.setEstado(EstadoReserva.CANCELADA);
        reservaClaseRepository.save(reserva);
    }

    /**
     * El profesor o recepción marcan si el socio asistió a la clase (registro de inasistencias).
     */
    @Transactional
    public ReservaDTO registrarAsistencia(Long idReserva, EstadoReserva estado) {
        if (estado != EstadoReserva.ASISTIO && estado != EstadoReserva.AUSENTE) {
            throw new IllegalArgumentException("El estado debe ser ASISTIO o AUSENTE");
        }
        ReservaClase reserva = buscar(idReserva);
        if (reserva.getEstado() == EstadoReserva.CANCELADA) {
            throw new IllegalArgumentException("La reserva está cancelada");
        }
        if (reserva.getFechaClase().isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("La clase todavía no se dictó");
        }
        reserva.setEstado(estado);
        return toDTO(reservaClaseRepository.save(reserva));
    }

    @Transactional(readOnly = true)
    public List<ReservaDTO> listarPorSocio(Long idUsuario) {
        return reservaClaseRepository.findBySocioIdUsuario(idUsuario)
                .stream().map(ReservaService::toDTO).toList();
    }

    @Transactional(readOnly = true)
    public List<ReservaDTO> listarPorHorario(Long idHorario, LocalDate fecha) {
        return reservaClaseRepository.findByHorarioIdHorarioAndFechaClaseOrderByFechaReserva(idHorario, fecha)
                .stream().map(ReservaService::toDTO).toList();
    }

    public static ReservaDTO toDTO(ReservaClase r) {
        return ReservaDTO.builder()
                .idReserva(r.getIdReserva())
                .idHorario(r.getHorario().getIdHorario())
                .idSocio(r.getSocio().getIdUsuario())
                .nombreSocio(r.getSocio().getNombreCompleto())
                .dni(r.getSocio().getDni())
                .fechaClase(r.getFechaClase())
                .fechaReserva(r.getFechaReserva())
                .estado(r.getEstado().name())
                .build();
    }
}
