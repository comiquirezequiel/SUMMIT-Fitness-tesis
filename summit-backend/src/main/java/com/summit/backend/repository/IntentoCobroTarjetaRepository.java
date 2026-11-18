package com.summit.backend.repository;

import com.summit.backend.model.EstadoIntento;
import com.summit.backend.model.IntentoCobroTarjeta;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface IntentoCobroTarjetaRepository extends JpaRepository<IntentoCobroTarjeta, Long> {

    Optional<IntentoCobroTarjeta> findByClave(String clave);

    // ¿Hay otro cobro con tarjeta de ese socio que se mandó hace instantes y todavía no terminó? (otro puesto)
    boolean existsByUsuarioIdUsuarioAndEstadoAndClaveNotAndCreadoAfter(Long idUsuario, EstadoIntento estado, String clave,
                                                                     LocalDateTime desde);

    // Los que Mercado Pago ya respondió y siguen sin registrarse (para la conciliación)
    List<IntentoCobroTarjeta> findByEstadoAndMpPaymentIdNotNullAndCreadoBeforeOrderByIdIntentoAsc(EstadoIntento estado,
                                                                                               LocalDateTime antesDe);
}
