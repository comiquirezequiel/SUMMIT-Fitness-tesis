package com.summit.backend.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Cierre de caja: lo que se contó en la caja, lo que se retira y, si hay diferencia, por qué.
 */
public record CierreRequestDTO(
        @NotNull(message = "Indicá cuánto efectivo contaste en la caja")
        BigDecimal efectivoContado,

        // null = no se retira nada (todo queda de fondo para el turno siguiente)
        BigDecimal retiro,

        @Size(max = 300, message = "La observación no puede superar los 300 caracteres")
        String observacion,

        // Desde cuándo es el turno que vio quien cierra (opcional): si otra persona cerró la caja mientras tanto, el
        // turno abierto ya es otro y este cierre no se hace
        LocalDateTime desde
) {
    public CierreRequestDTO(BigDecimal efectivoContado, BigDecimal retiro, String observacion) {
        this(efectivoContado, retiro, observacion, null);
    }
}
