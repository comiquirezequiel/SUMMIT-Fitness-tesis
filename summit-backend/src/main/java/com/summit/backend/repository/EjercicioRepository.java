package com.summit.backend.repository;

import com.summit.backend.model.Ejercicio;
import com.summit.backend.model.GrupoMuscular;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EjercicioRepository extends JpaRepository<Ejercicio, Long> {
    // Los ocultos no se listan (ver Ejercicio.oculto)
    Page<Ejercicio> findByOcultoFalse(Pageable pageable);
    List<Ejercicio> findByOcultoFalse(Sort sort);
    List<Ejercicio> findByGrupoMuscularAndOcultoFalseOrderByNombre(GrupoMuscular grupoMuscular);
    Optional<Ejercicio> findByNombreIgnoreCase(String nombre);
    boolean existsByNombreIgnoreCase(String nombre);
    boolean existsByNombreIgnoreCaseAndIdEjercicioNot(String nombre, Long idEjercicio);
}
