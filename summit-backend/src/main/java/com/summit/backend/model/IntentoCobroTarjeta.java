package com.summit.backend.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Constancia de un cobro con tarjeta desde antes de mandarlo a Mercado Pago. Si Mercado Pago toma el pago y después no
 * se puede registrar (se cayó la base, se detuvo el servicio), acá queda todo lo necesario para registrarlo: una tarea
 * lo hace sola, y el reintento de recepción también. Así ningún cobro hecho en Mercado Pago queda sin su pago.
 */
@Entity
@Table(name = "intentos_cobro_tarjeta",
        indexes = @Index(name = "idx_intento_estado", columnList = "estado, creado"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IntentoCobroTarjeta {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_intento")
    private Long idIntento;

    // La clave del intento que manda el panel (la misma que se le pasa a Mercado Pago)
    @Column(name = "clave", nullable = false, length = 64, unique = true)
    private String clave;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @Column(name = "monto", nullable = false, precision = 10, scale = 2)
    private BigDecimal monto;

    // El cobro tal como se pidió y se calculó (CobroRequestDTO y PresupuestoDTO en JSON): con eso se registra el pago
    @Column(name = "pedido", nullable = false, columnDefinition = "TEXT")
    private String pedido;

    @Column(name = "detalle", nullable = false, columnDefinition = "TEXT")
    private String detalle;

    // Email del empleado que cobró (null si no se sabe)
    @Column(name = "registrado_por_email", length = 150)
    private String registradoPorEmail;

    // Lo que respondió Mercado Pago (null mientras no respondió)
    @Column(name = "mp_payment_id", length = 40)
    private String mpPaymentId;

    @Column(name = "mp_estado", length = 30)
    private String mpEstado;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "estado", nullable = false, length = 15)
    private EstadoIntento estado;

    @Column(name = "creado", nullable = false)
    private LocalDateTime creado;

    // El pago que quedó registrado (null mientras está abierto, o si se rechazó)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pago_id")
    private PagoHistorial pago;

    @PrePersist
    protected void onCreate() {
        if (this.creado == null) this.creado = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        if (this.estado == null) this.estado = EstadoIntento.ABIERTO;
    }
}
