package com.summit.backend.repository;

import com.summit.backend.model.CertificadoMedico;
import com.summit.backend.model.EstadoLegalCertificado;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CertificadoMedicoRepository extends JpaRepository<CertificadoMedico, Long> {
    Optional<CertificadoMedico> findFirstByUsuarioIdUsuarioOrderByFechaVencimientoDesc(Long idUsuario);

    Optional<CertificadoMedico> findFirstByUsuarioIdUsuarioAndEstadoLegalNotOrderByFechaVencimientoDesc(
            Long idUsuario, EstadoLegalCertificado estadoLegal);

    /**
     * El certificado que rige para el ingreso: el de vencimiento más lejano que no fue rechazado.
     * Así, rechazar un certificado nuevo (ej. ilegible) no le quita el ingreso a quien tiene otro vigente.
     * Si todos fueron rechazados, devuelve el último (y el control de acceso bloquea por "rechazado").
     */
    default Optional<CertificadoMedico> certificadoQueRige(Long idUsuario) {
        return findFirstByUsuarioIdUsuarioAndEstadoLegalNotOrderByFechaVencimientoDesc(idUsuario, EstadoLegalCertificado.RECHAZADO)
                .or(() -> findFirstByUsuarioIdUsuarioOrderByFechaVencimientoDesc(idUsuario));
    }

    List<CertificadoMedico> findByUsuarioIdUsuario(Long idUsuario);

    // Todos los certificados, del que vence más tarde al primero (listado de socios: el que rige de cada uno)
    List<CertificadoMedico> findAllByOrderByFechaVencimientoDesc();

    // Seguimiento: hasta cuándo tiene apto cada socio (sin contar los rechazados), como filas [idUsuario, vencimiento]
    @org.springframework.data.jpa.repository.Query("SELECT c.usuario.idUsuario, MAX(c.fechaVencimiento) FROM CertificadoMedico c "
            + "WHERE c.estadoLegal <> com.summit.backend.model.EstadoLegalCertificado.RECHAZADO GROUP BY c.usuario.idUsuario")
    List<Object[]> vencimientoAptoPorSocio();
    List<CertificadoMedico> findByUsuarioIdUsuarioOrderByFechaEmisionDesc(Long idUsuario);
    List<CertificadoMedico> findByEstadoLegalInAndFechaVencimientoBefore(
            java.util.Collection<EstadoLegalCertificado> estados, java.time.LocalDate date);

    // Aptos a revisar: los pendientes con su socio y quien los dejó pendientes, del que hace más que espera al más nuevo
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"usuario", "revisadoPor"})
    List<CertificadoMedico> findByEstadoLegalOrderByFechaRevisionAscIdCertificadoAsc(EstadoLegalCertificado estado);

    long countByEstadoLegal(EstadoLegalCertificado estado);
}
