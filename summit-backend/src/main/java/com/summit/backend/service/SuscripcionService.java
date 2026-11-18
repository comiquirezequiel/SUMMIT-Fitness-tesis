package com.summit.backend.service;

import com.summit.backend.model.Plan;
import com.summit.backend.model.Suscripcion;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.SuscripcionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * Servicio de suscripciones.
 * Controla vencimientos y extiende la membresía cuando se registra un cobro (lo llama solo PagoService).
 */
@Service
@RequiredArgsConstructor
public class SuscripcionService {

    private final SuscripcionRepository suscripcionRepository;

    public List<Suscripcion> listarPorSocio(Long idUsuario) {
        return suscripcionRepository.findByUsuarioIdUsuario(idUsuario);
    }

    /**
     * Extiende o crea una suscripción al registrar un pago.
     * Si tiene una activa, suma días al vencimiento actual.
     * Si no tiene o está vencida, empieza desde hoy.
     * La membresía queda bloqueada hasta el final de la transacción: un congelamiento al mismo tiempo no pisa el
     * vencimiento nuevo.
     */
    @Transactional
    public Suscripcion extenderOcrearSuscripcion(Usuario usuario, Plan plan) {
        Suscripcion sub = suscripcionRepository.activasParaActualizar(usuario.getIdUsuario()).stream()
                .findFirst()
                .orElse(null);

        LocalDate hoy = LocalDate.now();
        LocalDate nuevaFechaVencimiento;
        LocalDate nuevaFechaInicio;

        if (sub != null && !sub.getFechaVencimiento().isBefore(hoy)) {
            // Extiende la actual
            nuevaFechaInicio = sub.getFechaInicio();
            nuevaFechaVencimiento = sub.getFechaVencimiento().plusDays(plan.getDuracionDias());
            
            sub.setPlan(plan);
            sub.setFechaVencimiento(nuevaFechaVencimiento);
            return suscripcionRepository.save(sub);
        } else {
            // Crea una nueva o estaba vencida
            nuevaFechaInicio = hoy;
            nuevaFechaVencimiento = hoy.plusDays(plan.getDuracionDias());
            
            Suscripcion nuevaSub = Suscripcion.builder()
                    .usuario(usuario)
                    .plan(plan)
                    .fechaInicio(nuevaFechaInicio)
                    .fechaVencimiento(nuevaFechaVencimiento)
                    .activa(true)
                    .build();
            return suscripcionRepository.save(nuevaSub);
        }
    }

    /**
     * Le saca a la membresía los días que había sumado un cobro que se anuló. Si con eso queda sin ningún día (la
     * membresía la había creado ese cobro), deja de estar activa. Devuelve el vencimiento que quedó (null si el socio
     * no tiene una membresía activa).
     */
    @Transactional
    public LocalDate quitarDias(Usuario usuario, int dias) {
        Suscripcion sub = suscripcionRepository.activasParaActualizar(usuario.getIdUsuario()).stream()
                .findFirst()
                .orElse(null);
        if (sub == null) {
            return null;
        }
        LocalDate vence = sub.getFechaVencimiento().minusDays(dias);
        if (!vence.isAfter(sub.getFechaInicio())) {
            sub.setFechaVencimiento(sub.getFechaInicio());
            sub.setActiva(false);
            suscripcionRepository.save(sub);
            return null;
        }
        sub.setFechaVencimiento(vence);
        suscripcionRepository.save(sub);
        return vence;
    }

    /**
     * Verifica si el socio tiene una suscripción activa con cuota al día.
     */
    public boolean verificarCuotaAlDia(Long idUsuario) {
        return suscripcionRepository
                .findFirstByUsuarioIdUsuarioAndActivaTrueOrderByFechaVencimientoDesc(idUsuario)
                .filter(s -> !s.getFechaVencimiento().isBefore(LocalDate.now()))
                .isPresent();
    }
}
