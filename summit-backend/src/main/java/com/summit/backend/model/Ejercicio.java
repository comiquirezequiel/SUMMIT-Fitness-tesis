package com.summit.backend.model;

import lombok.*;
import jakarta.persistence.*;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "ejercicios")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Ejercicio {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_ejercicio")
    private Long idEjercicio;

    @Column(name = "nombre", nullable = false, length = 100)
    private String nombre;

    @Column(name = "descripcion", length = 500)
    private String descripcion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR) // texto, no ENUM de MySQL: agregar valores no rompe la base
    @Column(name = "grupo_muscular", nullable = false, length = 30)
    private GrupoMuscular grupoMuscular;

    @Column(name = "url_media", length = 255) // URL gif / video / imagen
    private String urlMedia;

    @Column(name = "svg_target_id", length = 50) // Identificador en el SVG 2D
    private String svgTargetId;

    @Column(name = "patologias_contraindicadas", length = 500)
    private String patologiasContraindicadas; // Separadas por comas (ej. "HERNIA,CARDIACO,RODILLA")

    // Las contraindicaciones que puso el catálogo base la última vez que se sincronizó. Sirve para distinguir lo que
    // cambió el gimnasio a mano (se respeta) de lo que cambió el catálogo (se actualiza). null en los ejercicios que
    // cargó el gimnasio. No se manda al frontend.
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "contraindicaciones_catalogo", length = 500)
    private String contraindicacionesCatalogo;

    // Oculto: no aparece en el catálogo ni en el constructor de rutinas, pero las rutinas que ya lo usan
    // lo siguen mostrando. El catálogo base deja visibles los más usados de cada músculo del modelo 2D
    // (columna "oculto" de ejercicios_catalogo.csv). ColumnDefault: las filas que ya existían quedan visibles.
    @Column(name = "oculto", nullable = false)
    @ColumnDefault("false")
    private boolean oculto;
}
