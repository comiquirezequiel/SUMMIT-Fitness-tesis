package com.summit.backend.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Consentimiento por escrito de un socio o de un profesor para usar su cara en el ingreso (dato biométrico, Ley 25.326).
 * Sin uno vigente no se lo enrola. Al retirarlo o darse de baja se borran sus vectores; esta fila queda, con la fecha del
 * retiro, para poder acreditar que lo había dado.
 */
@Entity
@Table(name = "consentimientos_biometricos", indexes = @Index(name = "idx_consentimientos_usuario", columnList = "usuario_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConsentimientoBiometrico {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_consentimiento")
    private Long idConsentimiento;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @Column(name = "fecha", nullable = false)
    private LocalDateTime fecha;

    // Quién hizo el alta en el panel (null: se hizo con enrolar.py, o es de antes de la V8)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "registrado_por_id")
    private Usuario registradoPor;

    // null = vigente
    @Column(name = "fecha_retiro")
    private LocalDateTime fechaRetiro;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "retirado_por_id")
    private Usuario retiradoPor;
}
