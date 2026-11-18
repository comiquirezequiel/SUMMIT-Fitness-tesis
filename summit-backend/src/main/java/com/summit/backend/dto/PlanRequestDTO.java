package com.summit.backend.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Alta o edición de un plan. En la edición solo cambian los datos enviados; en el alta, el nombre y el precio son
 * obligatorios (lo controla PlanService). No lleva id: un alta nunca pisa un plan que ya existe.
 */
public record PlanRequestDTO(
        @Size(min = 2, max = 50, message = "El nombre debe tener entre 2 y 50 caracteres")
        String nombrePlan,

        @Size(max = 255, message = "La descripción no puede exceder 255 caracteres")
        String descripcion,

        @DecimalMin(value = "0.01", message = "El precio debe ser mayor a cero")
        @Digits(integer = 8, fraction = 2, message = "El precio admite hasta 8 enteros y 2 decimales")
        BigDecimal precioBase,

        @Min(value = 1, message = "La duración debe ser de al menos 1 día")
        @Max(value = 730, message = "La duración no puede superar los 730 días")
        Integer duracionDias,

        // 0 o vacío = pase libre; 1 a 7 = días de acceso por semana
        @Min(value = 0, message = "Las veces por semana deben estar entre 1 y 7 (0 = pase libre)")
        @Max(value = 7, message = "Las veces por semana deben estar entre 1 y 7 (0 = pase libre)")
        Integer vecesPorSemana,

        Boolean activo
) {
}
