package com.summit.backend.service;

import com.summit.backend.dto.AptoPendienteDTO;
import com.summit.backend.model.CertificadoMedico;
import com.summit.backend.model.ConfiguracionAcceso;
import com.summit.backend.model.EstadoLegalCertificado;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.CertificadoMedicoRepository;
import com.summit.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Motor de validación de Apto Médico (Ley 5397).
 * Gestiona el registro y verificación estricta de la caducidad (365 días).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CertificadoMedicoService {

    private final CertificadoMedicoRepository certificadoRepository;
    private final UsuarioRepository usuarioRepository;
    private final ConfiguracionAccesoService configService;
    private final ArchivoService archivoService;
    private final FotoSocioService fotoSocioService;

    /**
     * Valida si el apto médico de un socio está vigente considerando las reglas de negocio globales.
     */
    public boolean isAptoMedicoVigente(Long idUsuario) {
        return esVigente(obtenerCertificadoActual(idUsuario), configService.obtenerConfiguracionGlobal());
    }

    /**
     * Vigente = existe, no fue rechazado y hoy no pasó el vencimiento + días de gracia.
     * Si el gimnasio decide no exigir certificado, siempre es vigente.
     */
    public boolean esVigente(Optional<CertificadoMedico> certificado, ConfiguracionAcceso config) {
        if (!config.isRequerirCertificadoMedico()) {
            return true;
        }
        if (certificado.isEmpty() || certificado.get().getEstadoLegal() == EstadoLegalCertificado.RECHAZADO) {
            return false;
        }
        LocalDate fechaLimiteConGracia = certificado.get().getFechaVencimiento()
                .plusDays(config.getDiasGraciaCertificado());
        return !LocalDate.now().isAfter(fechaLimiteConGracia);
    }

    public Optional<CertificadoMedico> obtenerCertificadoActual(Long idUsuario) {
        return certificadoRepository.certificadoQueRige(idUsuario);
    }

    public List<CertificadoMedico> listarPorSocio(Long idUsuario) {
        return certificadoRepository.findByUsuarioIdUsuarioOrderByFechaEmisionDesc(idUsuario);
    }

    /**
     * Certificado de un socio (valida que el certificado pertenezca a ese socio).
     */
    public CertificadoMedico buscarDelSocio(Long idSocio, Long idCertificado) {
        return certificadoRepository.findById(idCertificado)
                .filter(c -> c.getUsuario().getIdUsuario().equals(idSocio))
                .orElseThrow(() -> new NoSuchElementException("Certificado no encontrado"));
    }

    /**
     * Registra un nuevo certificado médico ya revisado por quien lo carga: queda VIGENTE.
     */
    static final String MOTIVO_NO_APTO = "El certificado dice que NO es apto para la actividad física";

    public CertificadoMedico registrarCertificado(Long idUsuario, MultipartFile archivo, LocalDate fechaEmision,
                                                  String observacionesPatologias, String resumenIa) {
        return registrarCertificado(idUsuario, archivo, fechaEmision, observacionesPatologias, resumenIa, false, null);
    }

    /**
     * Registra un nuevo certificado médico (PDF o imagen) para un socio.
     * La fecha de vencimiento se calcula automáticamente a 365 días desde la emisión.
     *
     * <p>pendiente: quien lo carga no decide si el apto está bien y lo deja para que lo revise un profesor
     * (PENDIENTE_REVISION). Mientras tanto habilita el ingreso igual que uno vigente; las patologías y el resumen
     * que se carguen (por ejemplo, los que propuso la IA) quedan sin confirmar hasta que alguien lo apruebe.
     * emailAutor es quien lo dejó pendiente (queda registrado).</p>
     */
    public CertificadoMedico registrarCertificado(Long idUsuario, MultipartFile archivo, LocalDate fechaEmision,
                                                  String observacionesPatologias, String resumenIa,
                                                  boolean pendiente, String emailAutor) {
        return registrarCertificado(idUsuario, archivo, fechaEmision, observacionesPatologias, resumenIa, pendiente,
                null, emailAutor);
    }

    /**
     * Como el anterior, con lo que el certificado dice sobre la aptitud (aptoDeclarado: lo que confirmó quien lo cargó,
     * null si no lo indicó). Un NO APTO se guarda, para que quede constancia, pero RECHAZADO: no habilita el ingreso.
     */
    public CertificadoMedico registrarCertificado(Long idUsuario, MultipartFile archivo, LocalDate fechaEmision,
                                                  String observacionesPatologias, String resumenIa,
                                                  boolean pendiente, Boolean aptoDeclarado, String emailAutor) {
        Usuario socio = usuarioRepository.findById(idUsuario)
                .filter(u -> u.getRol() == Rol.SOCIO)
                .orElseThrow(() -> new NoSuchElementException("Socio no encontrado"));

        // Primero se validan las fechas y los textos, así un certificado inválido no deja archivos guardados
        LocalDate fechaVencimiento = calcularVencimiento(fechaEmision);
        String patologias = textoOpcional(observacionesPatologias, 500, "Las patologías");
        String resumen = textoOpcional(resumenIa, 1000, "El resumen");
        String rutaArchivo = archivoService.guardar(archivo, "certificados", "socio-" + idUsuario);

        try {
            CertificadoMedico certificado = CertificadoMedico.builder()
                    .usuario(socio)
                    .archivoUrl(rutaArchivo)
                    .fechaEmision(fechaEmision)
                    .fechaVencimiento(fechaVencimiento)
                    .estadoLegal(pendiente ? EstadoLegalCertificado.PENDIENTE_REVISION : EstadoLegalCertificado.VIGENTE)
                    .observacionesPatologias(patologias)
                    .resumenIa(resumen)
                    .aptoDeclarado(aptoDeclarado)
                    .build();
            if (Boolean.FALSE.equals(aptoDeclarado)) {
                certificado.setEstadoLegal(EstadoLegalCertificado.RECHAZADO);
                certificado.setMotivoRechazo(MOTIVO_NO_APTO);
            }
            if (pendiente || Boolean.FALSE.equals(aptoDeclarado)) {
                certificado.setRevisadoPor(revisor(emailAutor));
                certificado.setFechaRevision(LocalDateTime.now());
            }
            return certificadoRepository.save(certificado);
        } catch (RuntimeException e) {
            archivoService.eliminar(rutaArchivo);
            throw e;
        }
    }

    /**
     * Corrige las patologías y el resumen de un certificado (por ejemplo, al confirmar lo que propuso
     * el asistente de IA). Reemplaza los dos campos: vacío los borra.
     *
     * <p>Este es el ÚNICO punto donde lo que leyó la IA llega a la base de datos, y solo se llama cuando una
     * persona toca "Guardar en la ficha" (supervisión humana). @Transactional: la lectura y el guardado ocurren
     * en una misma transacción. buscarDelSocio(...) garantiza que el certificado sea de ese socio.</p>
     */
    @Transactional
    public CertificadoMedico actualizarObservaciones(Long idSocio, Long idCertificado,
                                                     String observacionesPatologias, String resumenIa) {
        CertificadoMedico certificado = buscarDelSocio(idSocio, idCertificado);
        certificado.setObservacionesPatologias(textoOpcional(observacionesPatologias, 500, "Las patologías"));
        certificado.setResumenIa(textoOpcional(resumenIa, 1000, "El resumen"));
        return certificadoRepository.save(certificado);
    }

    /**
     * Revisión de un certificado. Deciden ADMIN, RECEPCION y también el PROFESOR, que es a quien más le corresponde
     * leer un apto físico.
     * <ul>
     *   <li>PENDIENTE_REVISION: recepción o el admin dejan un certificado vigente para que lo revise un profesor
     *       (no les toca decidir, o dudan de lo que leyó la IA). Sigue habilitando el ingreso. El profesor no manda
     *       a pendiente: resuelve.</li>
     *   <li>VIGENTE: aprueba uno pendiente o vuelve a aprobar uno rechazado por error. El vencimiento se recalcula
     *       desde la emisión y no se puede si ya pasaron 365 días.</li>
     *   <li>RECHAZADO (con motivo): deja de habilitar el ingreso aunque no esté vencido (ilegible, no es del socio,
     *       datos que no coinciden...). Si el socio tiene otro certificado vigente, sigue entrando con ese.</li>
     * </ul>
     * Queda registrado quién lo revisó y cuándo. Que esté pendiente no le saca la decisión a nadie: recepción y el
     * admin también pueden aprobarlo o rechazarlo.
     */
    @Transactional
    public CertificadoMedico cambiarEstado(Long idSocio, Long idCertificado, EstadoLegalCertificado nuevoEstado,
                                           String motivo, String emailRevisor) {
        return cambiarEstado(idSocio, idCertificado, nuevoEstado, motivo, false, emailRevisor);
    }

    /**
     * Como el anterior. confirmaApto: quien revisa leyó el certificado y confirma que el médico SÍ autoriza la
     * actividad; hace falta para aprobar uno que se cargó como NO APTO (se había leído mal).
     */
    @Transactional
    public CertificadoMedico cambiarEstado(Long idSocio, Long idCertificado, EstadoLegalCertificado nuevoEstado,
                                           String motivo, boolean confirmaApto, String emailRevisor) {
        CertificadoMedico certificado = buscarDelSocio(idSocio, idCertificado);
        if (Boolean.FALSE.equals(certificado.getAptoDeclarado()) && nuevoEstado != EstadoLegalCertificado.RECHAZADO) {
            if (!confirmaApto || nuevoEstado != EstadoLegalCertificado.VIGENTE) {
                throw new IllegalStateException("Este certificado se cargó como NO APTO: para aprobarlo, confirmá que "
                        + "el médico sí autoriza la actividad física");
            }
            certificado.setAptoDeclarado(true);
        }
        Usuario revisor = revisor(emailRevisor);
        EstadoLegalCertificado actual = certificado.getEstadoLegal();
        if (nuevoEstado == EstadoLegalCertificado.RECHAZADO) {
            if (actual == EstadoLegalCertificado.RECHAZADO) {
                throw new IllegalStateException("El certificado ya está rechazado");
            }
            String motivoLimpio = motivo == null ? "" : motivo.trim();
            if (motivoLimpio.length() < 5) {
                throw new IllegalArgumentException("Escribí el motivo del rechazo (queda registrado)");
            }
            if (motivoLimpio.length() > 200) {
                throw new IllegalArgumentException("El motivo no puede superar los 200 caracteres");
            }
            certificado.setEstadoLegal(EstadoLegalCertificado.RECHAZADO);
            certificado.setMotivoRechazo(motivoLimpio);
        } else if (nuevoEstado == EstadoLegalCertificado.VIGENTE) {
            if (actual != EstadoLegalCertificado.RECHAZADO && actual != EstadoLegalCertificado.PENDIENTE_REVISION) {
                throw new IllegalStateException("Solo se puede aprobar un certificado pendiente o rechazado");
            }
            // Si ya pasaron 365 días desde la emisión, calcularVencimiento lo impide con un mensaje claro
            certificado.setFechaVencimiento(calcularVencimiento(certificado.getFechaEmision()));
            certificado.setEstadoLegal(EstadoLegalCertificado.VIGENTE);
            certificado.setMotivoRechazo(null);
        } else if (nuevoEstado == EstadoLegalCertificado.PENDIENTE_REVISION) {
            if (revisor != null && revisor.getRol() == Rol.PROFESOR) {
                throw new AccessDeniedException("Dejar un certificado pendiente le corresponde a recepción o al administrador");
            }
            if (actual != EstadoLegalCertificado.VIGENTE) {
                throw new IllegalStateException("Solo se puede dejar pendiente un certificado vigente");
            }
            if (certificado.getFechaVencimiento().isBefore(LocalDate.now())) {
                throw new IllegalStateException("El certificado ya venció: no hay nada que revisar");
            }
            certificado.setEstadoLegal(EstadoLegalCertificado.PENDIENTE_REVISION);
        } else {
            throw new IllegalArgumentException("El estado solo puede ser VIGENTE, RECHAZADO o PENDIENTE_REVISION");
        }
        certificado.setRevisadoPor(revisor);
        certificado.setFechaRevision(LocalDateTime.now());
        return certificadoRepository.save(certificado);
    }

    /**
     * Certificados que esperan la revisión de un profesor, del que hace más que espera al más nuevo.
     */
    @Transactional(readOnly = true)
    public List<AptoPendienteDTO> pendientesDeRevision() {
        List<CertificadoMedico> pendientes = certificadoRepository
                .findByEstadoLegalOrderByFechaRevisionAscIdCertificadoAsc(EstadoLegalCertificado.PENDIENTE_REVISION);
        Map<Long, Long> fotos = fotoSocioService.versiones(
                pendientes.stream().map(c -> c.getUsuario().getIdUsuario()).collect(Collectors.toSet()));
        return pendientes.stream()
                .map(c -> AptoPendienteDTO.builder()
                        .idSocio(c.getUsuario().getIdUsuario())
                        .nombreSocio(c.getUsuario().getNombreCompleto())
                        .dni(c.getUsuario().getDni())
                        .fotoVersion(fotos.get(c.getUsuario().getIdUsuario()))
                        .certificado(c)
                        .build())
                .toList();
    }

    public long cantidadPendientesDeRevision() {
        return certificadoRepository.countByEstadoLegal(EstadoLegalCertificado.PENDIENTE_REVISION);
    }

    private Usuario revisor(String email) {
        return email == null ? null : usuarioRepository.findByEmail(email).orElse(null);
    }

    // Texto opcional: vacío → null (no se guardan cadenas vacías); más largo que la columna → error claro (400)
    // en lugar de que la base de datos falle con un error técnico.
    private static String textoOpcional(String texto, int maximo, String campo) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        String limpio = texto.trim();
        if (limpio.length() > maximo) {
            throw new IllegalArgumentException(campo + " no pueden superar los " + maximo + " caracteres");
        }
        return limpio;
    }

    private LocalDate calcularVencimiento(LocalDate fechaEmision) {
        if (fechaEmision == null) {
            throw new IllegalArgumentException("La fecha de emisión es obligatoria");
        }
        // No permitir emitir certificados en el futuro
        if (fechaEmision.isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("La fecha de emisión no puede ser futura");
        }
        // Si el certificado ya tiene más de 365 días en el momento de la carga, se rechaza
        LocalDate fechaVencimiento = fechaEmision.plusDays(365);
        if (fechaVencimiento.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("El certificado ya se encuentra vencido (> 365 días)");
        }
        return fechaVencimiento;
    }

    /**
     * Cron Job: Ejecuta todos los días a las 00:00.
     * Revoca automáticamente el acceso (marca como VENCIDO) a los certificados caducados.
     */
    @Scheduled(cron = "0 0 0 * * ?")
    @EventListener(ApplicationReadyEvent.class) // también al arrancar: la PC del gimnasio suele estar apagada a las 00:00
    public void procesarCertificadosVencidos() {
        log.info("Ejecutando proceso por lotes: Revocación de certificados médicos vencidos (Ley 5397)");

        // Uno pendiente de revisión que llega a su vencimiento también vence: ya no hay nada que revisar
        List<CertificadoMedico> vencidos = certificadoRepository.findByEstadoLegalInAndFechaVencimientoBefore(
                List.of(EstadoLegalCertificado.VIGENTE, EstadoLegalCertificado.PENDIENTE_REVISION), LocalDate.now());

        if (vencidos.isEmpty()) {
            log.info("No se encontraron certificados vencidos el día de hoy.");
            return;
        }

        for (CertificadoMedico cert : vencidos) {
            cert.setEstadoLegal(EstadoLegalCertificado.VENCIDO);
            log.info("Revocando certificado del usuario ID: {}", cert.getUsuario().getIdUsuario());
        }

        certificadoRepository.saveAll(vencidos);
        log.info("Se revocaron {} certificados médicos.", vencidos.size());
    }
}
