package com.summit.backend.repository;

import com.summit.backend.model.PlantillaFacial;
import com.summit.backend.model.TipoPlantillaFacial;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PlantillaFacialRepository extends JpaRepository<PlantillaFacial, Long> {

    // Todas, con su socio: es lo que carga el servicio de la cámara para reconocer
    @EntityGraph(attributePaths = "usuario")
    List<PlantillaFacial> findAllByOrderByUsuarioIdUsuarioAscIdPlantillaAsc();

    List<PlantillaFacial> findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(Long idUsuario, TipoPlantillaFacial tipo);

    long countByUsuarioIdUsuarioAndTipo(Long idUsuario, TipoPlantillaFacial tipo);

    boolean existsByUsuarioIdUsuario(Long idUsuario);

    // Las personas enroladas (para la renovación del alta, una por una)
    @Query("SELECT DISTINCT p.usuario.idUsuario FROM PlantillaFacial p")
    List<Long> usuariosEnrolados();

    @Modifying
    @Query("DELETE FROM PlantillaFacial p WHERE p.usuario.idUsuario = :idUsuario")
    int borrarDelSocio(@Param("idUsuario") Long idUsuario);

    // Recepción anuló el ingreso: la lectura que salió de él no sirve (la cámara pudo confundir a la persona)
    @Modifying
    @Query("DELETE FROM PlantillaFacial p WHERE p.log.idLog = :idLog")
    int borrarDelIngreso(@Param("idLog") Long idLog);

    // Versión de la galería: cambia con cualquier alta, baja o lectura nueva (un borrado baja la cantidad y un agregado
    // sube el id más alto). El servicio de la cámara la consulta para saber si tiene que recargar
    @Query("SELECT COUNT(p), COALESCE(MAX(p.idPlantilla), 0) FROM PlantillaFacial p")
    List<Object[]> cantidadYUltimoId();
}
