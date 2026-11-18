package com.summit.backend.repository;

import com.summit.backend.model.Ejercicio;
import com.summit.backend.model.RutinaEjercicio;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RutinaEjercicioRepository extends JpaRepository<RutinaEjercicio, Long> {
    void deleteByEjercicio(Ejercicio ejercicio);
}
