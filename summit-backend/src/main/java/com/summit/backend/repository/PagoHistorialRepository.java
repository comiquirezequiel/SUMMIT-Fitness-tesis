package com.summit.backend.repository;

import com.summit.backend.model.EstadoPago;
import com.summit.backend.model.MetodoPago;
import com.summit.backend.model.PagoHistorial;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface PagoHistorialRepository extends JpaRepository<PagoHistorial, Long> {

    // Historial de un socio (ficha), con plan y personal en la misma consulta
    @EntityGraph(attributePaths = {"plan", "registradoPor", "verificadoPor"})
    List<PagoHistorial> findByUsuarioIdUsuarioOrderByFechaPagoDesc(Long idUsuario);

    // Trae socio, plan y personal en la misma consulta para el listado de caja
    @Override
    @EntityGraph(attributePaths = {"usuario", "plan", "registradoPor", "verificadoPor"})
    Page<PagoHistorial> findAll(Pageable pageable);

    // Listado de caja filtrado por estado (ej. los "a verificar")
    @EntityGraph(attributePaths = {"usuario", "plan", "registradoPor", "verificadoPor"})
    Page<PagoHistorial> findByEstadoPago(EstadoPago estadoPago, Pageable pageable);

    // Para confirmar un pago "a verificar": bloquea la fila para que dos personas no lo aprueben a la vez
    // (aprobarlo dos veces extendería la membresía dos veces)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PagoHistorial p WHERE p.idPago = :idPago")
    Optional<PagoHistorial> findParaActualizar(@Param("idPago") Long idPago);

    boolean existsByMpPaymentId(String mpPaymentId);

    Optional<PagoHistorial> findByMpPaymentId(String mpPaymentId);

    // El cobro que ya dejó ese intento (el mismo pedido repetido por un corte de conexión)
    Optional<PagoHistorial> findByClaveIdempotencia(String claveIdempotencia);

    // Cobros con tarjeta que Mercado Pago dejó en proceso (se revisan solos, ver CobroConTarjetaService)
    List<PagoHistorial> findByEstadoPagoAndMpPaymentIdNotNullAndMetodoPagoIn(EstadoPago estadoPago, Collection<MetodoPago> metodos);

    // ¿Tiene un cobro reciente a verificar que ya resolvió la matrícula (cobrada o bonificada)? No se le vuelve a cobrar
    boolean existsByUsuarioIdUsuarioAndEstadoPagoAndMatriculaMontoIsNotNullAndFechaPagoAfter(Long idUsuario,
                                                                                            EstadoPago estadoPago,
                                                                                            LocalDateTime desde);

    // ¿Pagó aparte la matrícula (alta con débito automático) después de esa fecha? No se le vuelve a cobrar
    boolean existsByUsuarioIdUsuarioAndSoloMatriculaTrueAndEstadoPagoAndAnuladoFalseAndFechaPagoAfter(Long idUsuario,
                                                                                                    EstadoPago estadoPago,
                                                                                                    LocalDateTime desde);

    // El último cobro reciente del socio que no fue rechazado (para avisar antes de cobrarle otra vez)
    @EntityGraph(attributePaths = {"plan", "registradoPor"})
    Optional<PagoHistorial> findFirstByUsuarioIdUsuarioAndEstadoPagoNotAndFechaPagoAfterOrderByFechaPagoDesc(
            Long idUsuario, EstadoPago estadoPago, LocalDateTime desde);

    // ¿Tiene un cobro reciente en ese estado? (ficha de un socio: un cobro a verificar no se vuelve a cobrar)
    boolean existsByUsuarioIdUsuarioAndEstadoPagoAndFechaPagoAfter(Long idUsuario, EstadoPago estadoPago, LocalDateTime desde);

    // Socios con algún cobro reciente en ese estado (lista de socios: los que tienen un cobro a verificar)
    @Query("SELECT DISTINCT p.usuario.idUsuario FROM PagoHistorial p WHERE p.estadoPago = :estado AND p.fechaPago > :desde")
    Set<Long> sociosConPagosDesde(@Param("estado") EstadoPago estado, @Param("desde") LocalDateTime desde);

    // Métricas: cobros aprobados de un rango, como filas [fechaPago, monto, metodoPago, nombrePlan] (la matrícula
    // cobrada aparte va como "Matrícula", no como el plan del débito)
    @Query("SELECT p.fechaPago, p.montoAbonado, p.metodoPago, "
            + "CASE WHEN p.soloMatricula = true THEN 'Matrícula' ELSE p.plan.nombrePlan END FROM PagoHistorial p "
            + "WHERE p.estadoPago = com.summit.backend.model.EstadoPago.APROBADO AND p.anulado = false "
            + "AND p.fechaPago >= :desde AND p.fechaPago < :hasta")
    List<Object[]> aprobadosEntre(@Param("desde") LocalDateTime desde, @Param("hasta") LocalDateTime hasta);

    // La caja suma solo lo que efectivamente entró: los pagos APROBADOS, en la fecha en que se acreditaron (no en la
    // que se cargaron). Los anulados restan aparte, en la fecha en que se anularon (anuladosPorMetodoEntre)
    @Query("SELECT COALESCE(SUM(p.montoAbonado), 0) FROM PagoHistorial p "
            + "WHERE p.fechaAcreditacion >= :desde AND p.estadoPago = com.summit.backend.model.EstadoPago.APROBADO")
    BigDecimal sumarDesde(@Param("desde") LocalDateTime desde);

    long countByEstadoPagoAndFechaAcreditacionGreaterThanEqual(EstadoPago estadoPago, LocalDateTime desde);

    // Cobros acreditados en un rango (un turno de caja, el día), como filas [metodoPago, total, cantidad]
    @Query("SELECT p.metodoPago, COALESCE(SUM(p.montoAbonado), 0), COUNT(p) FROM PagoHistorial p "
            + "WHERE p.estadoPago = com.summit.backend.model.EstadoPago.APROBADO "
            + "AND p.fechaAcreditacion >= :desde AND p.fechaAcreditacion < :hasta GROUP BY p.metodoPago")
    List<Object[]> aprobadosPorMetodoEntre(@Param("desde") LocalDateTime desde, @Param("hasta") LocalDateTime hasta);

    // Cobros anulados en un rango, como filas [metodoPago, total, cantidad]: el contraasiento de la caja
    @Query("SELECT p.metodoPago, COALESCE(SUM(p.montoAbonado), 0), COUNT(p) FROM PagoHistorial p "
            + "WHERE p.anulado = true AND p.fechaAnulacion >= :desde AND p.fechaAnulacion < :hasta GROUP BY p.metodoPago")
    List<Object[]> anuladosPorMetodoEntre(@Param("desde") LocalDateTime desde, @Param("hasta") LocalDateTime hasta);

    // El primer cobro acreditado: donde empieza el primer turno de una caja que nunca se cerró
    @Query("SELECT MIN(p.fechaAcreditacion) FROM PagoHistorial p "
            + "WHERE p.estadoPago = com.summit.backend.model.EstadoPago.APROBADO")
    LocalDateTime primeraAcreditacion();

    // Cobros aprobados (sin anular) de un rango con descuento o matrícula bonificada, con socio, plan y quién cobró:
    // el reporte de descuentos por empleado
    @EntityGraph(attributePaths = {"usuario", "plan", "registradoPor"})
    @Query("SELECT p FROM PagoHistorial p WHERE p.estadoPago = com.summit.backend.model.EstadoPago.APROBADO "
            + "AND p.anulado = false AND p.fechaPago >= :desde AND p.fechaPago < :hasta "
            + "AND (p.descuentoNombre IS NOT NULL OR p.matriculaMonto = 0) ORDER BY p.fechaPago DESC")
    List<PagoHistorial> conDescuentoEntre(@Param("desde") LocalDateTime desde, @Param("hasta") LocalDateTime hasta);

    // Pagos "a verificar": cuántos son y cuánto suman (todavía no cuentan como ingreso)
    long countByEstadoPago(EstadoPago estadoPago);

    @Query("SELECT COALESCE(SUM(p.montoAbonado), 0) FROM PagoHistorial p WHERE p.estadoPago = :estado")
    BigDecimal sumarPorEstado(@Param("estado") EstadoPago estado);
}
