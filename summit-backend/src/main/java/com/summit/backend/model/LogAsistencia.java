package com.summit.backend.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;

@Entity
@Table(name = "logs_asistencia", indexes = {
        @Index(name = "idx_logs_fecha", columnList = "fecha_hora"),
        @Index(name = "idx_logs_usuario_res_fecha", columnList = "usuario_id, resultado, fecha_hora")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LogAsistencia {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_log")
    private Long idLog;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @Column(name = "fecha_hora", nullable = false)
    private LocalDateTime fechaHora;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR) // texto, no ENUM de MySQL: agregar valores no rompe la base
    @Column(name = "tipo_evento", nullable = false, length = 20)
    private TipoEventoAsistencia tipoEvento;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR) // texto, no ENUM de MySQL: agregar valores no rompe la base
    @Column(name = "resultado", nullable = false, length = 35)
    private ResultadoAsistencia resultado;

    // Ingreso por excepción: el empleado que lo autorizó y el motivo (auditoría).
    // @JsonIgnore: en el historial solo sale el nombre (ver autorizadoPorNombre), no la cuenta completa del empleado
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "autorizado_por_id")
    private Usuario autorizadoPor;

    @Column(name = "motivo_excepcion", length = 200)
    private String motivoExcepcion;

    // Cómo se identificó a quien entró: DNI en recepción o reconocimiento facial
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "metodo", nullable = false, length = 10)
    private MetodoIngreso metodo;

    // Reconocimiento facial: similitud con que se lo reconoció (para auditar y calibrar). Null con DNI
    @Column(name = "puntaje_facial")
    private Double puntajeFacial;

    // Ingreso anulado por recepción (resultado ANULADO): qué resultado tenía, quién lo anuló, cuándo y por qué
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "resultado_anulado", length = 35)
    private ResultadoAsistencia resultadoAnulado;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "anulado_por_id")
    private Usuario anuladoPor;

    @Column(name = "fecha_anulacion")
    private LocalDateTime fechaAnulacion;

    @Column(name = "motivo_anulacion", length = 200)
    private String motivoAnulacion;

    @JsonProperty("anuladoPorNombre")
    public String nombreAnuladoPor() {
        return anuladoPor != null ? anuladoPor.getNombreCompleto() : null;
    }

    @JsonProperty("autorizadoPorNombre")
    public String nombreAutorizadoPor() {
        return autorizadoPor != null ? autorizadoPor.getNombreCompleto() : null;
    }

    @PrePersist
    public void prePersist() {
        if (this.fechaHora == null) this.fechaHora = LocalDateTime.now();
        if (this.metodo == null) this.metodo = MetodoIngreso.DNI;
    }
}
