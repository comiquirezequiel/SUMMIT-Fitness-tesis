package com.summit.backend.repository;

import com.summit.backend.model.CandadoCaja;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CandadoCajaRepository extends JpaRepository<CandadoCaja, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CandadoCaja c WHERE c.idCandado = :id")
    Optional<CandadoCaja> bloquear(@Param("id") Long id);
}
