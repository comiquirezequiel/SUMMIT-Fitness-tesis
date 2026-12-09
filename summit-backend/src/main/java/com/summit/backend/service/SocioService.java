package com.summit.backend.service;

import com.summit.backend.dto.SocioRequestDTO;
import com.summit.backend.dto.SocioResponseDTO;
import com.summit.backend.dto.SocioUpdateRequestDTO;
import com.summit.backend.model.CertificadoMedico;
import com.summit.backend.model.ConfiguracionAcceso;
import com.summit.backend.model.Congelamiento;
import com.summit.backend.model.Descuento;
import com.summit.backend.model.EstadoLegalCertificado;
import com.summit.backend.model.EstadoPago;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.PerfilSocio;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Suscripcion;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.PagoHistorialRepository;
import com.summit.backend.repository.PerfilSocioRepository;
import com.summit.backend.repository.SuscripcionRepository;
import com.summit.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Servicio exclusivo para la gestión de Socios.
 * Coordina la entidad Usuario (Rol.SOCIO), su perfil y el motor de Apto Médico.
 */
@Service
@RequiredArgsConstructor
public class SocioService {

    private final UsuarioRepository usuarioRepository;
    private final PerfilSocioRepository perfilSocioRepository;
    private final CertificadoMedicoService certificadoMedicoService;
    private final SuscripcionRepository suscripcionRepository;
    private final ConfiguracionAccesoService configService;
    private final PasswordEncoder passwordEncoder;
    private final PasswordService passwordService;
    private final DescuentoService descuentoService;
    private final CongelamientoService congelamientoService;
    private final PagoHistorialRepository pagoHistorialRepository;
    private final DebitoAutomaticoService debitoAutomaticoService;
    private final com.summit.backend.repository.CertificadoMedicoRepository certificadoMedicoRepository;
    private final com.summit.backend.service.facial.ReconocimientoFacialService reconocimientoFacialService;

    public List<SocioResponseDTO> listarTodos() {
        ConfiguracionAcceso config = configService.obtenerConfiguracionGlobal();
        Map<Long, LocalDate> congelados = congelamientoService.congeladosHoy();
        Set<Long> conCobroAVerificar = pagoHistorialRepository.sociosConPagosDesde(EstadoPago.PENDIENTE, desdeCobrosAVerificar());
        // Certificado, perfil y membresía de todos los socios en tres consultas (antes eran tres o más por socio: con
        // 2.000 socios, miles de consultas cada vez que se abría la lista)
        Map<Long, CertificadoMedico> certificados = new HashMap<>();
        Map<Long, CertificadoMedico> rechazados = new HashMap<>();
        for (CertificadoMedico c : certificadoMedicoRepository.findAllByOrderByFechaVencimientoDesc()) {
            // El que rige: el de vencimiento más lejano que no fue rechazado; si todos lo fueron, el último
            (c.getEstadoLegal() == EstadoLegalCertificado.RECHAZADO ? rechazados : certificados)
                    .putIfAbsent(c.getUsuario().getIdUsuario(), c);
        }
        Map<Long, PerfilSocio> perfiles = new HashMap<>();
        perfilSocioRepository.todosConDescuento().forEach(p -> perfiles.put(p.getUsuario().getIdUsuario(), p));
        Map<Long, Suscripcion> membresias = new HashMap<>();
        suscripcionRepository.activasConPlan().forEach(s -> membresias.putIfAbsent(s.getUsuario().getIdUsuario(), s));

        return usuarioRepository.findByRol(Rol.SOCIO).stream()
                .map(usuario -> {
                    Long id = usuario.getIdUsuario();
                    return mapToDTO(usuario, config, congelados.get(id), conCobroAVerificar.contains(id),
                            Optional.ofNullable(certificados.getOrDefault(id, rechazados.get(id))), perfiles.get(id),
                            membresias.get(id));
                })
                .collect(Collectors.toList());
    }

    public SocioResponseDTO buscarPorId(Long id) {
        return mapToDTO(buscarSocio(id), configService.obtenerConfiguracionGlobal());
    }

    @Transactional
    public SocioResponseDTO crearSocio(SocioRequestDTO request) {
        String email = textoOpcional(request.email()); // opcional: sin email queda en null (la columna admite varios)
        if (email != null && usuarioRepository.existsByEmail(email)) {
            throw new IllegalArgumentException("El email ya se encuentra registrado");
        }
        if (usuarioRepository.existsByDni(request.dni())) {
            throw new IllegalArgumentException("El DNI ya se encuentra registrado");
        }

        Usuario nuevoSocio = Usuario.builder()
                .dni(request.dni())
                .nombreCompleto(request.nombreCompleto().trim())
                .email(email)
                // Los socios no entran al sistema: la columna es obligatoria, así que lleva una al azar que nadie conoce
                .password(passwordEncoder.encode(passwordService.alAzar()))
                .telefono(textoOpcional(request.telefono()))
                .rol(Rol.SOCIO)
                .estado(EstadoUsuario.ACTIVO)
                .build();
        nuevoSocio = usuarioRepository.save(nuevoSocio);

        perfilSocioRepository.save(PerfilSocio.builder()
                .usuario(nuevoSocio)
                .fechaNacimiento(request.fechaNacimiento())
                .genero(textoOpcional(request.genero()))
                .domicilio(textoOpcional(request.domicilio()))
                .ciudad(textoOpcional(request.ciudad()))
                .objetivo(textoOpcional(request.objetivo()))
                .observaciones(textoOpcional(request.observaciones()))
                .descuento(request.idDescuento() != null ? descuentoService.activo(request.idDescuento()) : null)
                .build());

        return mapToDTO(nuevoSocio, configService.obtenerConfiguracionGlobal());
    }

    @Transactional
    public SocioResponseDTO actualizarSocio(Long id, SocioUpdateRequestDTO request) {
        Usuario socio = buscarSocio(id);

        // Si se cambia el email (es opcional), que no lo use otro
        String email = textoOpcional(request.email());
        if (email != null && !email.equalsIgnoreCase(socio.getEmail()) && usuarioRepository.existsByEmail(email)) {
            throw new IllegalArgumentException("El nuevo email ya se encuentra registrado por otro usuario");
        }

        socio.setNombreCompleto(request.nombreCompleto().trim());
        socio.setEmail(email);
        socio.setTelefono(textoOpcional(request.telefono()));
        socio = usuarioRepository.save(socio);

        // Los socios creados antes de existir el perfil no lo tienen: se crea al editar
        Usuario usuario = socio;
        PerfilSocio perfil = perfilSocioRepository.findByUsuarioIdUsuario(id)
                .orElseGet(() -> PerfilSocio.builder().usuario(usuario).build());
        perfil.setFechaNacimiento(request.fechaNacimiento());
        perfil.setGenero(textoOpcional(request.genero()));
        perfil.setDomicilio(textoOpcional(request.domicilio()));
        perfil.setCiudad(textoOpcional(request.ciudad()));
        perfil.setObjetivo(textoOpcional(request.objetivo()));
        perfil.setObservaciones(textoOpcional(request.observaciones()));
        perfil.setDescuento(descuentoElegido(request.idDescuento(), perfil.getDescuento()));
        perfilSocioRepository.save(perfil);

        return mapToDTO(socio, configService.obtenerConfiguracionGlobal());
    }

    // Se puede dejar el descuento que ya tenía aunque después se haya desactivado; para elegir otro, tiene que estar activo
    private Descuento descuentoElegido(Long idDescuento, Descuento actual) {
        if (idDescuento == null) {
            return null;
        }
        if (actual != null && actual.getIdDescuento().equals(idDescuento)) {
            return actual;
        }
        return descuentoService.activo(idDescuento);
    }

    /**
     * Baja lógica del socio (pasa a CANCELADO) y borrado de sus datos faciales. Si tiene un débito automático vigente, primero se da de baja en
     * Mercado Pago: si no, le seguiría cobrando todos los meses. Si Mercado Pago no confirma, el socio no se da de baja.
     *
     * @param emailQuien quien lo da de baja (queda en la adhesión)
     * @return un aviso para mostrar si el débito no se pudo cancelar en Mercado Pago por falta de credencial; null si no
     * @throws MercadoPagoClient.MercadoPagoNoDisponibleException si Mercado Pago está configurado y no respondió
     */
    @Transactional
    public String cancelarSocio(Long id, String emailQuien) {
        Usuario socio = buscarSocio(id);
        DebitoAutomaticoService.BajaDelDebito debito;
        try {
            debito = debitoAutomaticoService.darDeBajaAlCancelarSocio(id, emailQuien);
        } catch (MercadoPagoClient.MercadoPagoNoDisponibleException e) {
            throw new MercadoPagoClient.MercadoPagoNoDisponibleException("El socio tiene débito automático y no se pudo "
                    + "dar de baja en Mercado Pago, así que sigue activo (si no, le seguiría cobrando). Probá de nuevo "
                    + "en un momento. Detalle: " + e.getMessage());
        }
        socio.setEstado(EstadoUsuario.CANCELADO);
        usuarioRepository.save(socio);
        // Dato biométrico (Ley 25.326): con la baja se borran sus vectores faciales y su consentimiento queda retirado
        reconocimientoFacialService.borrarDatosFaciales(id, emailQuien);
        // Sin la credencial de Mercado Pago el sistema no puede cancelar el débito allá: se avisa para hacerlo a mano
        return debito != DebitoAutomaticoService.BajaDelDebito.SOLO_EN_EL_SISTEMA ? null
                : socio.getNombreCompleto() + " quedó dado de baja y su débito automático también, pero solo en el "
                + "sistema: esta instalación no tiene configurada la credencial de Mercado Pago (MP_ACCESS_TOKEN), así "
                + "que no se pudo cancelar allá. Si la adhesión es real, cancelala desde la cuenta de Mercado Pago del "
                + "gimnasio: si no, le sigue cobrando.";
    }

    /**
     * Reactiva a un socio dado de baja.
     */
    public SocioResponseDTO reactivarSocio(Long id) {
        Usuario socio = buscarSocio(id);
        socio.setEstado(EstadoUsuario.ACTIVO);
        return mapToDTO(usuarioRepository.save(socio), configService.obtenerConfiguracionGlobal());
    }

    private Usuario buscarSocio(Long id) {
        return usuarioRepository.findById(id)
                .filter(u -> u.getRol() == Rol.SOCIO)
                .orElseThrow(() -> new NoSuchElementException("No encontramos a ese socio: puede que lo hayan dado de baja. Actualizá la pantalla"));
    }

    private static String textoOpcional(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }

    // Desde cuándo un cobro a verificar sigue en curso (ver PagoService.DIAS_COBRO_A_VERIFICAR)
    private static LocalDateTime desdeCobrosAVerificar() {
        return LocalDateTime.now().minusDays(PagoService.DIAS_COBRO_A_VERIFICAR);
    }

    private SocioResponseDTO mapToDTO(Usuario usuario, ConfiguracionAcceso config) {
        LocalDate congeladaHasta = congelamientoService.vigente(usuario.getIdUsuario(), LocalDate.now())
                .map(Congelamiento::getHasta)
                .orElse(null);
        boolean cobroAVerificar = pagoHistorialRepository.existsByUsuarioIdUsuarioAndEstadoPagoAndFechaPagoAfter(
                usuario.getIdUsuario(), EstadoPago.PENDIENTE, desdeCobrosAVerificar());
        return mapToDTO(usuario, config, congeladaHasta, cobroAVerificar);
    }

    private SocioResponseDTO mapToDTO(Usuario usuario, ConfiguracionAcceso config, LocalDate congeladaHasta,
                                      boolean cobroAVerificar) {
        return mapToDTO(usuario, config, congeladaHasta, cobroAVerificar,
                certificadoMedicoService.obtenerCertificadoActual(usuario.getIdUsuario()),
                perfilSocioRepository.findByUsuarioIdUsuario(usuario.getIdUsuario()).orElse(null),
                suscripcionRepository
                        .findFirstByUsuarioIdUsuarioAndActivaTrueOrderByFechaVencimientoDesc(usuario.getIdUsuario())
                        .orElse(null));
    }

    private SocioResponseDTO mapToDTO(Usuario usuario, ConfiguracionAcceso config, LocalDate congeladaHasta,
                                      boolean cobroAVerificar, Optional<CertificadoMedico> certificado,
                                      PerfilSocio perfil, Suscripcion sub) {
        boolean membresiaAlDia = false;
        if (!config.isRequerirMembresiaActiva()) {
            membresiaAlDia = true;
        } else if (sub != null) {
            LocalDate limite = sub.getFechaVencimiento().plusDays(config.getDiasGraciaMembresia());
            membresiaAlDia = !LocalDate.now().isAfter(limite);
        }

        return SocioResponseDTO.builder()
                .idSocio(usuario.getIdUsuario())
                .dni(usuario.getDni())
                .nombreCompleto(usuario.getNombreCompleto())
                .email(usuario.getEmail())
                .telefono(usuario.getTelefono())
                .estado(usuario.getEstado())
                .fechaCreacion(usuario.getFechaCreacion())
                .aptoMedicoVigente(certificadoMedicoService.esVigente(certificado, config))
                .vencimientoApto(certificado.map(CertificadoMedico::getFechaVencimiento).orElse(null))
                .planActual(sub != null ? sub.getPlan().getNombrePlan() : "Sin Plan")
                .idPlanActual(sub != null ? sub.getPlan().getIdPlan() : null)
                .vencimientoMembresia(sub != null ? sub.getFechaVencimiento() : null)
                .membresiaAlDia(membresiaAlDia)
                .cobroAVerificar(cobroAVerificar)
                .congeladaHasta(congeladaHasta)
                .idDescuentoHabitual(perfil != null && perfil.getDescuento() != null ? perfil.getDescuento().getIdDescuento() : null)
                .descuentoHabitual(perfil != null && perfil.getDescuento() != null ? perfil.getDescuento().getNombre() : null)
                .fechaNacimiento(perfil != null ? perfil.getFechaNacimiento() : null)
                .genero(perfil != null ? perfil.getGenero() : null)
                .domicilio(perfil != null ? perfil.getDomicilio() : null)
                .ciudad(perfil != null ? perfil.getCiudad() : null)
                .objetivo(perfil != null ? perfil.getObjetivo() : null)
                .observaciones(perfil != null ? perfil.getObservaciones() : null)
                .fotoVersion(FotoSocioService.version(perfil))
                .build();
    }
}
