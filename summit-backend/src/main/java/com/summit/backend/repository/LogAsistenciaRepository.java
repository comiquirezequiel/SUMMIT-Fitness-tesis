package com.summit.backend.repository;

import com.summit.backend.model.LogAsistencia;
import com.summit.backend.model.ResultadoAsistencia;
import com.summit.backend.model.Rol;
import com.summit.backend.model.TipoEventoAsistencia;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface LogAsistenciaRepository extends JpaRepository<LogAsistencia, Long> {
    List<LogAsistencia> findByUsuarioIdUsuarioOrderByFechaHoraDesc(Long idUsuario);

    // Los últimos N ingresos del socio (la ficha no necesita años de historial)
    List<LogAsistencia> findByUsuarioIdUsuarioOrderByFechaHoraDesc(Long idUsuario, org.springframework.data.domain.Pageable pagina);

    // Tablero de recepción: los ingresos sin las salidas del personal (tipo CHECKOUT, ver AsistenciaPersonalService)
    @EntityGraph(attributePaths = "usuario")
    List<LogAsistencia> findByTipoEventoNotAndFechaHoraBetweenOrderByFechaHoraDesc(
            TipoEventoAsistencia tipoEvento, LocalDateTime inicio, LocalDateTime fin);

    long countByTipoEventoNotAndFechaHoraBetween(TipoEventoAsistencia tipoEvento, LocalDateTime desde, LocalDateTime hasta);
    // Lo mismo sin los anulados (no fueron ingresos)
    long countByTipoEventoNotAndResultadoNotAndFechaHoraBetween(TipoEventoAsistencia tipoEvento, ResultadoAsistencia resultado,
                                                                LocalDateTime desde, LocalDateTime hasta);
    long countByResultadoAndTipoEventoNotAndFechaHoraBetween(ResultadoAsistencia resultado, TipoEventoAsistencia tipoEvento,
                                                             LocalDateTime desde, LocalDateTime hasta);

    // Ingresos de un socio con un resultado dado en un rango (se usa para el límite semanal)
    List<LogAsistencia> findByUsuarioIdUsuarioAndResultadoAndFechaHoraBetween(
            Long idUsuario, ResultadoAsistencia resultado, LocalDateTime desde, LocalDateTime hasta);

    // Recepción: un intento de ingreso denegado de un socio desde una fecha (el de su ficha en pantalla). Si recepción
    // lo resuelve en el momento (cobra la cuota, termina el congelamiento o lo deja pasar por excepción), se actualiza
    // ese mismo registro: el socio llegó una sola vez
    @Query("SELECT l FROM LogAsistencia l WHERE l.idLog = :idLog AND l.usuario.idUsuario = :idUsuario "
            + "AND l.tipoEvento = com.summit.backend.model.TipoEventoAsistencia.INGRESO_MOLINETE "
            + "AND l.resultado <> com.summit.backend.model.ResultadoAsistencia.PERMITIDO "
            + "AND l.resultado <> com.summit.backend.model.ResultadoAsistencia.ANULADO "
            + "AND l.fechaHora >= :desde")
    Optional<LogAsistencia> intentoDenegado(@Param("idLog") Long idLog, @Param("idUsuario") Long idUsuario,
                                            @Param("desde") LocalDateTime desde);

    boolean existsByIdLogAndUsuarioRolNot(Long idLog, Rol rol);

    // Renovación del alta facial: si recepción le anuló a esta persona un ingreso por la cámara desde una fecha
    boolean existsByUsuarioIdUsuarioAndMetodoAndResultadoAndFechaAnulacionAfter(
            Long idUsuario, com.summit.backend.model.MetodoIngreso metodo, ResultadoAsistencia resultado,
            LocalDateTime desde);

    // Métricas: ingresos efectivos de socios (permitidos, sin contar las salidas ni el presentismo del personal) de un
    // rango, como filas [fechaHora, idUsuario, tipoEvento]
    @Query("SELECT l.fechaHora, l.usuario.idUsuario, l.tipoEvento FROM LogAsistencia l "
            + "WHERE l.resultado = com.summit.backend.model.ResultadoAsistencia.PERMITIDO "
            + "AND l.tipoEvento <> com.summit.backend.model.TipoEventoAsistencia.CHECKOUT "
            + "AND l.usuario.rol = com.summit.backend.model.Rol.SOCIO "
            + "AND l.fechaHora >= :desde AND l.fechaHora < :hasta")
    List<Object[]> ingresosPermitidos(@Param("desde") LocalDateTime desde, @Param("hasta") LocalDateTime hasta);

    // Seguimiento: último ingreso efectivo de cada socio, como filas [idUsuario, fechaHora]
    @Query("SELECT l.usuario.idUsuario, MAX(l.fechaHora) FROM LogAsistencia l "
            + "WHERE l.resultado = com.summit.backend.model.ResultadoAsistencia.PERMITIDO "
            + "AND l.tipoEvento <> com.summit.backend.model.TipoEventoAsistencia.CHECKOUT "
            + "AND l.usuario.rol = com.summit.backend.model.Rol.SOCIO GROUP BY l.usuario.idUsuario")
    List<Object[]> ultimoIngresoPorSocio();

    // Ocupación: ingresos efectivos de socios (sin el personal) de un rango, como filas [fechaHora, idUsuario]
    @Query("SELECT l.fechaHora, l.usuario.idUsuario FROM LogAsistencia l "
            + "WHERE l.resultado = com.summit.backend.model.ResultadoAsistencia.PERMITIDO "
            + "AND l.tipoEvento <> com.summit.backend.model.TipoEventoAsistencia.CHECKOUT "
            + "AND l.usuario.rol = com.summit.backend.model.Rol.SOCIO "
            + "AND l.fechaHora >= :desde AND l.fechaHora < :hasta")
    List<Object[]> ingresosDeSocios(@Param("desde") LocalDateTime desde, @Param("hasta") LocalDateTime hasta);
}
