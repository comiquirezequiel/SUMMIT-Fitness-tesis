package com.summit.backend.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Un vector facial de un socio o de un profesor: 384 números que describen la cara. No es una foto y no se puede
 * recuperar la original, pero identifica a la persona (y hay técnicas que reconstruyen una cara aproximada): dato
 * biométrico (Ley 25.326). Se guarda cifrado (CifradoFacial) y se borra con la baja.
 */
@Entity
@Table(name = "plantillas_faciales", indexes = @Index(name = "idx_plantillas_usuario", columnList = "usuario_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PlantillaFacial {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_plantilla")
    private Long idPlantilla;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "tipo", nullable = false, length = 10)
    private TipoPlantillaFacial tipo;

    // Vector cifrado con AES-GCM: 12 bytes de IV + 1.536 del vector + 16 de la etiqueta de autenticación (V7). Los de
    // antes de la V7 (solo SFace: 512 bytes de vector) quedan y summit-facial los ignora
    @Column(name = "vector_cifrado", nullable = false, length = 1600)
    private byte[] vectorCifrado;

    // Similitud con que se reconoció (solo las recientes)
    @Column(name = "puntaje")
    private Double puntaje;

    // El ingreso del que salió (solo las recientes): si ese ingreso se anula, la lectura se borra
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "log_id")
    private LogAsistencia log;

    // Solo las del alta: true si esta captura salió de una lectura reciente (RenovacionAlta) y fechaCreacion es la fecha
    // de la renovación; false si es una de las capturas originales
    @Column(name = "renovada", nullable = false)
    @Builder.Default
    private boolean renovada = false;

    @Column(name = "fecha_creacion", nullable = false)
    private LocalDateTime fechaCreacion;

    @PrePersist
    public void prePersist() {
        if (fechaCreacion == null) fechaCreacion = LocalDateTime.now();
    }
}
