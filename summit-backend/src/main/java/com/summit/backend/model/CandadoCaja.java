package com.summit.backend.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Una sola fila que se bloquea (SELECT ... FOR UPDATE) para que los movimientos de la caja pasen de a uno: cerrar el
 * turno, acreditar o anular un cobro y cargar o anular un gasto. Ver CandadoCajaService.
 */
@Entity
@Table(name = "caja_candado")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class CandadoCaja {

    public static final long UNICO = 1L;

    @Id
    @Column(name = "id_candado")
    private Long idCandado;
}
