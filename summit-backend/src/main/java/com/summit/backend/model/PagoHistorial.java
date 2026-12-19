package com.summit.backend.model;

import lombok.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "pago_historial", indexes = {
        @Index(name = "idx_pago_estado_fecha", columnList = "estado_pago, fecha_pago"),
        @Index(name = "idx_pago_estado_acreditacion", columnList = "estado_pago, fecha_acreditacion"),
        @Index(name = "idx_pago_usuario_fecha", columnList = "usuario_id, fecha_pago")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PagoHistorial {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_pago")
    private Long idPago;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id", nullable = false)
    private Plan plan;

    @Column(name = "monto_abonado", nullable = false, precision = 10, scale = 2)
    private BigDecimal montoAbonado;

    @Column(name = "fecha_pago", nullable = false)
    private LocalDateTime fechaPago;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR) // texto, no ENUM de MySQL: agregar valores no rompe la base
    @Column(name = "metodo_pago", nullable = false, length = 30)
    private MetodoPago metodoPago;

    @Column(name = "comprobante_nro", length = 50)
    private String comprobanteNro;

    // Solo un pago APROBADO extiende la membresía y suma en la caja.
    // columnDefinition con default: al agregar la columna a una base que ya tiene pagos, MySQL los completa
    // con 'APROBADO' (sin default quedarían vacíos y Java no podría leerlos como EstadoPago).
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "estado_pago", nullable = false, length = 20,
            columnDefinition = "varchar(20) not null default 'APROBADO'")
    @Builder.Default
    private EstadoPago estadoPago = EstadoPago.APROBADO;

    // Id del cobro en Mercado Pago (débito automático o tarjeta). Único: un mismo cobro nunca se registra dos veces.
    @Column(name = "mp_payment_id", length = 40, unique = true)
    private String mpPaymentId;

    // Clave del intento de cobro que manda el panel (una por cada vez que se abre el cobro). Única: si el mismo pedido
    // llega dos veces (se cortó la conexión y recepción reintentó), no se registra otro pago, se devuelve este
    @Column(name = "clave_idempotencia", length = 64, unique = true)
    private String claveIdempotencia;

    // Empleado que registró el cobro en recepción (null en los cobros automáticos)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "registrado_por_id")
    private Usuario registradoPor;

    // Quién confirmó o rechazó un pago que quedó "a verificar", y cuándo
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verificado_por_id")
    private Usuario verificadoPor;

    @Column(name = "fecha_verificacion")
    private LocalDateTime fechaVerificacion;

    // Detalle del cobro para el comprobante y la caja: montoAbonado = precioLista - descuentoMonto + matriculaMonto.
    // Los cobros anteriores a este detalle (y los débitos automáticos) los tienen en null
    @Column(name = "precio_lista", precision = 10, scale = 2)
    private BigDecimal precioLista;

    // Nombre del descuento del catálogo, o "Especial: <motivo>". null = sin descuento
    @Column(name = "descuento_nombre", length = 120)
    private String descuentoNombre;

    @Column(name = "descuento_monto", precision = 10, scale = 2)
    private BigDecimal descuentoMonto;

    // null = no correspondía matrícula; 0 = correspondía y se bonificó; más de 0 = se cobró
    @Column(name = "matricula_monto", precision = 10, scale = 2)
    private BigDecimal matriculaMonto;

    // Un cobro de solo la matrícula (el del alta con débito automático, que cobra el mes pero no la matrícula): no
    // extiende la membresía y su plan es el del débito. Sin precioLista: montoAbonado = matriculaMonto
    @Column(name = "solo_matricula", nullable = false, columnDefinition = "bit not null default 0")
    private boolean soloMatricula;

    // Hasta cuándo quedó paga la membresía con este cobro (para el comprobante). null mientras está a verificar, en los
    // rechazados y en los cobros anteriores a este dato
    @Column(name = "vence_membresia")
    private LocalDate venceMembresia;

    // Cuándo pasó a APROBADO en el sistema (null mientras no lo está). La caja y el resumen del día miran esta fecha y
    // no fechaPago: una transferencia cargada el lunes y confirmada el martes entra en la caja del martes, y un débito
    // automático entra cuando el sistema lo registra, no en la fecha de Mercado Pago (que puede ser de un turno ya
    // cerrado)
    @Column(name = "fecha_acreditacion")
    private LocalDateTime fechaAcreditacion;

    // Un cobro aprobado que el admin anuló (cargado por error): sigue en el historial, tachado. Los días de membresía
    // se devuelven y en la caja resta en el turno en que se anuló (fechaAnulacion), sin tocar cierres ya hechos
    @Column(name = "anulado", nullable = false, columnDefinition = "bit not null default 0")
    private boolean anulado;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "anulado_por_id")
    private Usuario anuladoPor;

    @Column(name = "fecha_anulacion")
    private LocalDateTime fechaAnulacion;

    @Column(name = "motivo_anulacion", length = 200)
    private String motivoAnulacion;

    @PrePersist
    public void prePersist() {
        // Con la precisión que guarda la base (microsegundos): así no se redondea y queda exacto para los turnos de caja
        if (this.fechaPago == null) this.fechaPago = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        if (this.estadoPago == null) this.estadoPago = EstadoPago.APROBADO;
        if (this.estadoPago == EstadoPago.APROBADO && this.fechaAcreditacion == null) this.fechaAcreditacion = this.fechaPago;
    }
}
