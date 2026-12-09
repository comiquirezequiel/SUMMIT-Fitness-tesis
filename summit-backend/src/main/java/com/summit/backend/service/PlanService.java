package com.summit.backend.service;

import com.summit.backend.dto.PlanRequestDTO;
import com.summit.backend.model.Plan;
import com.summit.backend.repository.PlanRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Servicio de gestión de planes del gimnasio.
 */
@Service
@RequiredArgsConstructor
public class PlanService {

    private final PlanRepository planRepository;
    private final DebitoAutomaticoService debitoAutomaticoService;

    public List<Plan> listar() {
        return planRepository.findAll();
    }

    public Plan buscarPorId(Long id) {
        return planRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Ese plan ya no existe: actualizá la pantalla"));
    }

    public Plan crear(PlanRequestDTO datos) {
        if (datos.nombrePlan() == null || datos.nombrePlan().isBlank()) {
            throw new IllegalArgumentException("El nombre del plan es obligatorio");
        }
        if (datos.precioBase() == null) {
            throw new IllegalArgumentException("El precio del plan es obligatorio");
        }
        String nombre = datos.nombrePlan().strip();
        controlarNombreLibre(nombre, null);
        return planRepository.save(Plan.builder()
                .nombrePlan(nombre)
                .descripcion(datos.descripcion())
                .precioBase(datos.precioBase())
                .duracionDias(datos.duracionDias())
                .vecesPorSemana(normalizarVecesPorSemana(datos.vecesPorSemana()))
                .activo(datos.activo())
                .build());
    }

    // Dos planes con el mismo nombre no se distinguen al cobrar (y la base tampoco los deja)
    private void controlarNombreLibre(String nombre, Long idPropio) {
        planRepository.findByNombrePlanIgnoreCase(nombre)
                .filter(otro -> !otro.getIdPlan().equals(idPropio))
                .ifPresent(otro -> {
                    throw new IllegalArgumentException("Ya existe un plan llamado \"" + otro.getNombrePlan() + "\"");
                });
    }

    /**
     * Actualización parcial: solo cambia los campos enviados.
     * Para pasar un plan a "pase libre" se envía vecesPorSemana = 0.
     */
    public Plan actualizar(Long id, PlanRequestDTO planData) {
        return actualizarConAviso(id, planData).plan();
    }

    /** El plan guardado y, si cambió el precio y algún débito automático no se pudo actualizar, el aviso para el admin. */
    public record PlanActualizado(Plan plan, String avisoDebitos) {
    }

    public PlanActualizado actualizarConAviso(Long id, PlanRequestDTO planData) {
        Plan plan = buscarPorId(id);
        BigDecimal precioAnterior = plan.getPrecioBase();
        if (planData.nombrePlan() != null && !planData.nombrePlan().isBlank()) {
            String nombre = planData.nombrePlan().strip();
            controlarNombreLibre(nombre, id);
            plan.setNombrePlan(nombre);
        }
        if (planData.descripcion() != null) plan.setDescripcion(planData.descripcion());
        if (planData.precioBase() != null) plan.setPrecioBase(planData.precioBase());
        if (planData.duracionDias() != null) plan.setDuracionDias(planData.duracionDias());
        if (planData.vecesPorSemana() != null) {
            plan.setVecesPorSemana(normalizarVecesPorSemana(planData.vecesPorSemana()));
        }
        if (planData.activo() != null) plan.setActivo(planData.activo()); // permite reactivar un plan
        Plan guardado = planRepository.save(plan);
        // Nuevo precio: los socios con débito automático en este plan lo pagan desde el próximo cobro
        String aviso = null;
        if (guardado.getPrecioBase() != null
                && (precioAnterior == null || guardado.getPrecioBase().compareTo(precioAnterior) != 0)) {
            aviso = debitoAutomaticoService.actualizarMontoDelPlan(guardado.getIdPlan(), guardado.getPrecioBase()).aviso();
        }
        return new PlanActualizado(guardado, aviso);
    }

    /**
     * null o 0 = pase libre (se guarda null); 1 a 7 = días de acceso por semana.
     */
    private Integer normalizarVecesPorSemana(Integer veces) {
        if (veces == null || veces == 0) return null;
        if (veces < 1 || veces > 7) {
            throw new IllegalArgumentException("Las veces por semana deben estar entre 1 y 7 (0 = pase libre)");
        }
        return veces;
    }

    public void desactivar(Long id) {
        Plan plan = buscarPorId(id);
        plan.setActivo(false);
        planRepository.save(plan);
    }
}
