package com.summit.backend.repository;

import com.summit.backend.model.ClaseHorario;
import com.summit.backend.model.DiaSemana;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;

import java.util.List;

public interface ClaseHorarioRepository extends JpaRepository<ClaseHorario, Long> {
    List<ClaseHorario> findByClaseIdClase(Long idClase);

    // Bloquea el horario mientras se reserva: dos reservas a la vez pasan de a una y la segunda ve el cupo real
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM ClaseHorario h WHERE h.idHorario = :idHorario")
    Optional<ClaseHorario> findParaReservar(@Param("idHorario") Long idHorario);
    // Horarios de clases activas de un día, con la clase y su profesor (agenda y control de superposición)
    @EntityGraph(attributePaths = {"clase", "clase.profesor"})
    List<ClaseHorario> findByDiaSemanaAndClaseActivaTrueOrderByHoraInicio(DiaSemana diaSemana);
}
