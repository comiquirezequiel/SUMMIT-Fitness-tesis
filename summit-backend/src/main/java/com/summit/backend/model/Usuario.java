package com.summit.backend.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;

@Entity
@Table(name = "usuarios")
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"}) // proxies LAZY de Hibernate
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Usuario {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_usuario")
    private Long idUsuario;

    @Column(name = "dni", unique = true, nullable = false, length = 15)
    private String dni;

    @Column(name = "nombre_completo", nullable = false, length = 100)
    private String nombreCompleto;

    // Obligatorio para el personal (es su usuario para entrar); los socios pueden no tenerlo (V9)
    @Column(name = "email", unique = true, length = 100)
    private String email;

    @JsonIgnore // el hash nunca sale en las respuestas de la API
    @Column(name = "password", nullable = false, length = 255)
    private String password;

    @Column(name = "telefono", length = 25)
    private String telefono;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR) // texto, no ENUM de MySQL: agregar valores no rompe la base
    @Column(name = "rol", nullable = false, length = 20)
    private Rol rol;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR) // texto, no ENUM de MySQL: agregar valores no rompe la base
    @Column(name = "estado", nullable = false, length = 20)
    private EstadoUsuario estado;

    @Column(name = "fecha_creacion")
    private LocalDateTime fechaCreacion;

    // La contraseña es temporal (la dio recepción o el admin): hay que cambiarla al entrar. Mientras tanto el
    // backend solo deja cambiarla (JwtAuthenticationFilter)
    @Column(name = "debe_cambiar_password", nullable = false)
    private boolean debeCambiarPassword;

    // Último cambio de contraseña: los tokens emitidos antes dejan de servir
    @JsonIgnore
    @Column(name = "password_cambiada")
    private LocalDateTime passwordCambiada;

    // Último cierre de sesión: los tokens emitidos antes dejan de servir (igual que con el cambio de contraseña)
    @JsonIgnore
    @Column(name = "sesiones_desde")
    private LocalDateTime sesionesDesde;

    @PrePersist
    public void prePersist() {
        this.fechaCreacion = LocalDateTime.now();
        if (this.estado == null) {
            this.estado = EstadoUsuario.ACTIVO;
        }
    }
}
