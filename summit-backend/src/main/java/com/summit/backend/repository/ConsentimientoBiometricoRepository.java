package com.summit.backend.repository;

import com.summit.backend.model.ConsentimientoBiometrico;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConsentimientoBiometricoRepository extends JpaRepository<ConsentimientoBiometrico, Long> {

    // El vigente (el último que firmó, si volvió a enrolarse)
    Optional<ConsentimientoBiometrico> findFirstByUsuarioIdUsuarioAndFechaRetiroIsNullOrderByIdConsentimientoDesc(Long idUsuario);

    List<ConsentimientoBiometrico> findByUsuarioIdUsuarioAndFechaRetiroIsNull(Long idUsuario);
}
