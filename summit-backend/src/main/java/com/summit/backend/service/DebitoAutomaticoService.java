package com.summit.backend.service;

import tools.jackson.databind.JsonNode;
import com.summit.backend.dto.DebitoAutomaticoDTO;
import com.summit.backend.model.DebitoAutomatico;
import com.summit.backend.model.EstadoDebito;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.Plan;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.DebitoAutomaticoRepository;
import com.summit.backend.repository.PlanRepository;
import com.summit.backend.repository.UsuarioRepository;
import com.summit.backend.service.MercadoPagoClient.MercadoPagoNoDisponibleException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

/**
 * Débito automático mensual (opcional para el socio) con Mercado Pago Suscripciones.
 *
 * <p><b>Alta:</b> recepción elige el plan (y muestra un QR con el link); se crea la suscripción en
 * Mercado Pago y el socio la autoriza en el link eligiendo con qué pagar: dinero en cuenta de Mercado Pago o
 * cualquier tarjeta de débito, crédito o prepaga (las de Ualá, Naranja X, Banco Nación, etc.).</p>
 *
 * <p><b>Cobros:</b> Mercado Pago cobra solo cada mes. Una tarea programada le consulta cada hora qué cobró
 * (no hace falta que el sistema esté publicado en internet) y cada cobro aprobado se registra como pago y
 * extiende la membresía. Si un cobro se rechaza, la membresía vence como siempre y recepción ve la alerta.</p>
 *
 * <p><b>Baja:</b> con un clic desde recepción (Defensa del Consumidor: la baja tiene que poder hacerse por el
 * mismo medio que el alta). Solo se marca la baja si Mercado Pago la confirma: si no, seguiría
 * cobrando.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DebitoAutomaticoService {

    // Adhesiones que todavía pueden cobrar (o están por empezar a cobrar)
    private static final List<EstadoDebito> VIGENTES =
            List.of(EstadoDebito.PENDIENTE_AUTORIZACION, EstadoDebito.ACTIVO, EstadoDebito.PAUSADO);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final DebitoAutomaticoRepository debitoRepository;
    private final UsuarioRepository usuarioRepository;
    private final PlanRepository planRepository;
    private final PagoService pagoService;
    private final MercadoPagoClient mercadoPago;
    // Cada adhesión se sincroniza en su propia transacción: si una falla, las demás se guardan igual
    private final TransactionTemplate transaccion;

    // Una sincronización a la vez: la programada y la del botón "Actualizar" no se pisan
    private final Semaphore sincronizando = new Semaphore(1);

    /** Estado del débito de un socio para su ficha (debito = null si nunca se adhirió). */
    public record EstadoDebitoSocio(boolean habilitado, DebitoAutomaticoDTO debito) {
    }

    /** Resumen de una sincronización con Mercado Pago. */
    // Cuánto se sigue consultando en Mercado Pago una adhesión dada de baja (un período de cobro y unos días más)
    static final int DIAS_DE_SEGUIMIENTO_TRAS_LA_BAJA = 35;

    public record ResultadoSincronizacion(int revisados, int cobrosNuevos, int errores, boolean enCurso) {
    }

    public boolean habilitado() {
        return mercadoPago.habilitado();
    }

    @Transactional(readOnly = true)
    public List<DebitoAutomaticoDTO> listar(EstadoDebito estado) {
        List<DebitoAutomatico> lista = estado == null
                ? debitoRepository.findAllByOrderByFechaAltaDesc()
                : debitoRepository.findByEstadoInOrderByFechaAltaDesc(List.of(estado));
        return lista.stream().map(this::aDto).toList();
    }

    @Transactional(readOnly = true)
    public EstadoDebitoSocio delSocio(Long idSocio) {
        return new EstadoDebitoSocio(mercadoPago.habilitado(),
                debitoRepository.findFirstByUsuarioIdUsuarioOrderByFechaAltaDesc(idSocio).map(this::aDto).orElse(null));
    }

    /**
     * Crea la adhesión y la suscripción en Mercado Pago. Devuelve el link de autorización (el QR de recepción).
     * Si el socio tenía una adhesión que nunca autorizó, se reemplaza; si tiene una activa, primero hay que darla de baja.
     *
     * <p>Las llamadas a Mercado Pago (hasta 20 segundos cada una) van fuera de las transacciones: mientras se espera no
     * queda tomada una conexión a la base. Si Mercado Pago no crea la suscripción, la adhesión recién guardada se
     * borra: no queda una sin link.</p>
     */
    public DebitoAutomaticoDTO adherir(Long idSocio, Long idPlan, String emailPagador, String emailQuienDaDeAlta) {
        if (!mercadoPago.habilitado()) {
            throw new MercadoPagoNoDisponibleException(
                    "El débito automático no está configurado: falta la credencial de Mercado Pago (variable MP_ACCESS_TOKEN)");
        }
        // 1. Una adhesión anterior que nunca se autorizó: primero se cancela en Mercado Pago (si no responde, no se toca nada)
        String anteriorSinAutorizar = transaccion.execute(estado -> debitoRepository
                .findFirstByUsuarioIdUsuarioAndEstadoInOrderByFechaAltaDesc(idSocio, VIGENTES)
                .filter(d -> d.getEstado() == EstadoDebito.PENDIENTE_AUTORIZACION)
                .map(DebitoAutomatico::getMpPreapprovalId).orElse(null));
        if (anteriorSinAutorizar != null) {
            try {
                mercadoPago.cancelarSuscripcion(anteriorSinAutorizar);
            } catch (NoSuchElementException e) {
                log.info("La suscripción {} ya no existe en Mercado Pago", anteriorSinAutorizar);
            }
        }
        // 2. Se valida y se guarda la adhesión, esperando autorización
        AdhesionPreparada preparada = transaccion.execute(
                estado -> prepararAdhesion(idSocio, idPlan, emailPagador, emailQuienDaDeAlta));
        // 3. Se crea la suscripción en Mercado Pago
        String idSuscripcion;
        String link;
        try {
            JsonNode suscripcion = mercadoPago.crearSuscripcion(preparada.email(), preparada.motivo(),
                    "SUMMIT-DEB-" + preparada.idDebito(), preparada.monto(), preparada.meses());
            idSuscripcion = suscripcion.path("id").asText(null);
            link = suscripcion.path("init_point").asText(null);
            if (idSuscripcion == null || link == null) {
                throw new MercadoPagoNoDisponibleException("Mercado Pago no devolvió el link de autorización: probá de nuevo");
            }
        } catch (RuntimeException e) {
            transaccion.executeWithoutResult(estado -> debitoRepository.deleteById(preparada.idDebito()));
            throw e;
        }
        // 4. Se guarda el link
        return transaccion.execute(estado -> {
            DebitoAutomatico debito = debitoRepository.findById(preparada.idDebito()).orElseThrow();
            debito.setMpPreapprovalId(idSuscripcion);
            debito.setLinkAutorizacion(link);
            return aDto(debitoRepository.save(debito));
        });
    }

    private record AdhesionPreparada(Long idDebito, String email, String motivo, BigDecimal monto, int meses) {
    }

    // Valida el pedido y guarda la adhesión en PENDIENTE_AUTORIZACION (sin hablar con Mercado Pago)
    private AdhesionPreparada prepararAdhesion(Long idSocio, Long idPlan, String emailPagador, String emailQuienDaDeAlta) {
        Usuario socio = usuarioRepository.findById(idSocio)
                .orElseThrow(() -> new NoSuchElementException("No existe el socio " + idSocio));
        if (socio.getRol() != Rol.SOCIO) {
            throw new IllegalArgumentException("El débito automático es solo para socios");
        }
        if (socio.getEstado() == EstadoUsuario.CANCELADO) {
            throw new IllegalArgumentException("El socio está dado de baja");
        }
        Plan plan = planRepository.findById(idPlan)
                .orElseThrow(() -> new NoSuchElementException("No existe el plan " + idPlan));
        if (!Boolean.TRUE.equals(plan.getActivo())) {
            throw new IllegalArgumentException("El plan " + plan.getNombrePlan() + " no está activo");
        }
        if (plan.getPrecioBase() == null || plan.getPrecioBase().signum() <= 0) {
            throw new IllegalArgumentException("El plan " + plan.getNombrePlan() + " no tiene precio");
        }
        int meses = mesesDelPlan(plan);
        String email = emailPagador == null || emailPagador.isBlank() ? socio.getEmail() : emailPagador;
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("El socio no tiene email cargado: indicá el de su cuenta de Mercado Pago");
        }
        email = email.trim().toLowerCase();
        if (!EMAIL.matcher(email).matches()) {
            throw new IllegalArgumentException("El email de la cuenta de Mercado Pago no es válido");
        }

        Optional<DebitoAutomatico> vigente =
                debitoRepository.findFirstByUsuarioIdUsuarioAndEstadoInOrderByFechaAltaDesc(idSocio, VIGENTES);
        if (vigente.isPresent()) {
            DebitoAutomatico anterior = vigente.get();
            if (anterior.getEstado() != EstadoDebito.PENDIENTE_AUTORIZACION) {
                throw new IllegalStateException("El socio ya tiene un débito automático "
                        + (anterior.getEstado() == EstadoDebito.ACTIVO ? "activo" : "pausado")
                        + " (" + anterior.getPlan().getNombrePlan() + "). Para cambiar de plan, primero dalo de baja.");
            }
            // Nunca se autorizó: se reemplaza por el nuevo (en Mercado Pago ya se canceló, antes de esta transacción)
            marcarBaja(anterior, emailQuienDaDeAlta);
        }

        DebitoAutomatico debito = debitoRepository.save(DebitoAutomatico.builder()
                .usuario(socio)
                .plan(plan)
                .monto(plan.getPrecioBase())
                .estado(EstadoDebito.PENDIENTE_AUTORIZACION)
                .emailPagador(email)
                .creadoPor(usuarioPorEmail(emailQuienDaDeAlta))
                .build());

        return new AdhesionPreparada(debito.getIdDebito(), email, "SUMMIT Fitness - " + plan.getNombrePlan(),
                plan.getPrecioBase(), meses);
    }

    @Transactional
    public DebitoAutomaticoDTO darDeBaja(Long idDebito, String emailQuien) {
        DebitoAutomatico debito = debitoRepository.findById(idDebito)
                .orElseThrow(() -> new NoSuchElementException("No existe el débito automático " + idDebito));
        return aDto(baja(debito, emailQuien));
    }

    /**
     * Da de baja la adhesión vigente del socio, si tiene una (al darlo de baja del gimnasio: si no, Mercado Pago le
     * seguiría cobrando todos los meses). Como en darDeBaja, si Mercado Pago no confirma la baja se corta con una
     * excepción y no se marca nada.
     *
     * @return true si tenía una adhesión vigente y quedó dada de baja
     */
    @Transactional
    public boolean darDeBajaSiTiene(Long idSocio, String emailQuien) {
        return darDeBajaAlCancelarSocio(idSocio, emailQuien) != BajaDelDebito.NO_TENIA;
    }

    /** Qué pasó con el débito automático del socio al darlo de baja del gimnasio. */
    public enum BajaDelDebito {
        NO_TENIA,
        DADO_DE_BAJA,
        // Quedó dado de baja acá, pero en Mercado Pago hay que cancelarlo a mano: esta instalación no tiene la credencial
        SOLO_EN_EL_SISTEMA
    }

    /**
     * Como darDeBajaSiTiene, diciendo qué pasó. Si la instalación no tiene la credencial de Mercado Pago, el sistema no
     * puede cancelar nada allá (ni tampoco está registrando esos cobros): la adhesión se da de baja acá y se avisa que
     * hay que cancelarla desde la cuenta de Mercado Pago. Si la credencial está y Mercado Pago no responde, se corta con
     * una excepción y no se marca nada, como siempre.
     */
    @Transactional
    public BajaDelDebito darDeBajaAlCancelarSocio(Long idSocio, String emailQuien) {
        DebitoAutomatico debito = debitoRepository
                .findFirstByUsuarioIdUsuarioAndEstadoInOrderByFechaAltaDesc(idSocio, VIGENTES).orElse(null);
        if (debito == null) {
            return BajaDelDebito.NO_TENIA;
        }
        if (debito.getMpPreapprovalId() != null && !mercadoPago.habilitado()) {
            marcarBaja(debito, emailQuien);
            debitoRepository.save(debito);
            log.warn("El débito automático {} se dio de baja solo en el sistema: sin credencial de Mercado Pago no se "
                    + "puede cancelar la suscripción {} allá", debito.getIdDebito(), debito.getMpPreapprovalId());
            return BajaDelDebito.SOLO_EN_EL_SISTEMA;
        }
        baja(debito, emailQuien);
        return BajaDelDebito.DADO_DE_BAJA;
    }

    /**
     * Cuando el admin cambia el precio de un plan, se actualiza el monto de las adhesiones vigentes de ese plan
     * (rige desde el próximo cobro). Si Mercado Pago no responde para alguna, queda en el log y no frena el cambio.
     *
     * @return cuántas adhesiones se actualizaron y de qué socios no se pudo (siguen cobrando el precio anterior)
     */
    public MontosActualizados actualizarMontoDelPlan(Long idPlan, BigDecimal nuevoMonto) {
        int actualizadas = 0;
        List<String> fallidas = new java.util.ArrayList<>();
        for (DebitoAutomatico debito : debitoRepository.findByPlanIdPlanAndEstadoIn(idPlan, VIGENTES)) {
            try {
                if (estaEnMercadoPago(debito)) {
                    mercadoPago.actualizarMonto(debito.getMpPreapprovalId(), nuevoMonto);
                }
                debito.setMonto(nuevoMonto);
                debitoRepository.save(debito);
                actualizadas++;
            } catch (RuntimeException e) {
                log.warn("No se pudo actualizar el monto del débito automático {}: {}", debito.getIdDebito(), e.getMessage());
                fallidas.add(nombreDelSocio(debito));
            }
        }
        return new MontosActualizados(actualizadas, fallidas);
    }

    /** Resultado de cambiar el precio de un plan con débitos automáticos. */
    public record MontosActualizados(int actualizadas, List<String> fallidas) {

        /** Para mostrarle al admin; null si no falló ninguna. */
        public String aviso() {
            return fallidas.isEmpty() ? null : "El precio se guardó, pero Mercado Pago no actualizó el débito automático de "
                    + String.join(", ", fallidas) + ": siguen cobrando el precio anterior. Volvé a guardar el plan más "
                    + "tarde para reintentar.";
        }
    }

    private String nombreDelSocio(DebitoAutomatico debito) {
        try {
            return debito.getUsuario().getNombreCompleto();
        } catch (RuntimeException e) {
            return "la adhesión " + debito.getIdDebito();
        }
    }

    // ---------- Sincronización con Mercado Pago ----------

    /** Cada hora (configurable), sin intervención de nadie. Sin credencial no hace nada. */
    @Scheduled(fixedDelayString = "${summit.pagos.mp.sincronizar-ms:3600000}", initialDelay = 120_000)
    public void sincronizarProgramado() {
        if (!mercadoPago.habilitado()) {
            return;
        }
        ResultadoSincronizacion resultado = sincronizarTodos();
        if (resultado.cobrosNuevos() > 0 || resultado.errores() > 0) {
            log.info("Débitos automáticos: {} revisados, {} cobros nuevos, {} con error",
                    resultado.revisados(), resultado.cobrosNuevos(), resultado.errores());
        }
    }

    /** Botón "Sincronizar ahora" de recepción: revisa todas las adhesiones vigentes. */
    public ResultadoSincronizacion sincronizarTodos() {
        if (!mercadoPago.habilitado()) {
            throw new MercadoPagoNoDisponibleException(
                    "El débito automático no está configurado: falta la credencial de Mercado Pago (variable MP_ACCESS_TOKEN)");
        }
        if (!sincronizando.tryAcquire()) {
            return new ResultadoSincronizacion(0, 0, 0, true);
        }
        try {
            // Las vigentes y las dadas de baja en los últimos días: un cobro que Mercado Pago hizo entre la última
            // sincronización y la baja todavía no está registrado
            List<Long> ids = transaccion.execute(estado -> java.util.stream.Stream.concat(
                    debitoRepository.findByEstadoInOrderByFechaAltaDesc(VIGENTES).stream(),
                    debitoRepository.findByEstadoAndFechaBajaAfterAndMpPreapprovalIdNotNull(EstadoDebito.CANCELADO,
                            LocalDateTime.now().minusDays(DIAS_DE_SEGUIMIENTO_TRAS_LA_BAJA)).stream())
                    .map(DebitoAutomatico::getIdDebito).distinct().toList());
            int nuevos = 0;
            int errores = 0;
            for (Long id : ids == null ? List.<Long>of() : ids) {
                try {
                    nuevos += sincronizarUno(id);
                } catch (RuntimeException e) {
                    errores++;
                    log.warn("No se pudo sincronizar el débito automático {}: {}", id, e.getMessage());
                }
            }
            return new ResultadoSincronizacion(ids == null ? 0 : ids.size(), nuevos, errores, false);
        } finally {
            sincronizando.release();
        }
    }

    /** "Actualizar" de una sola adhesión (ficha del socio, después de autorizar en Mercado Pago). */
    public DebitoAutomaticoDTO sincronizar(Long idDebito) {
        sincronizarUno(idDebito);
        return transaccion.execute(estado -> debitoRepository.findById(idDebito).map(this::aDto)
                .orElseThrow(() -> new NoSuchElementException("No existe el débito automático " + idDebito)));
    }

    /**
     * Trae de Mercado Pago el estado de la suscripción y sus cobros. Cada cobro aprobado nuevo se registra como
     * pago (el id de Mercado Pago evita duplicados); un rechazo queda como alerta.
     *
     * @return cuántos cobros nuevos se registraron
     */
    private int sincronizarUno(Long idDebito) {
        if (!mercadoPago.habilitado()) {
            throw new MercadoPagoNoDisponibleException(
                    "El débito automático no está configurado: falta la credencial de Mercado Pago (variable MP_ACCESS_TOKEN)");
        }
        Integer nuevos = transaccion.execute(estado -> {
            DebitoAutomatico debito = debitoRepository.findById(idDebito)
                    .orElseThrow(() -> new NoSuchElementException("No existe el débito automático " + idDebito));
            if (!estaEnMercadoPago(debito)) {
                return 0;
            }
            JsonNode suscripcion;
            try {
                suscripcion = mercadoPago.obtenerSuscripcion(debito.getMpPreapprovalId());
            } catch (NoSuchElementException e) {
                // Ya no existe en Mercado Pago: no puede seguir cobrando
                if (debito.getEstado() != EstadoDebito.CANCELADO) {
                    marcarBaja(debito, null);
                }
                return 0;
            }
            actualizarDesde(debito, suscripcion);

            int registrados = 0;
            for (JsonNode cobro : mercadoPago.cobrosDeSuscripcion(debito.getMpPreapprovalId())) {
                JsonNode pago = cobro.path("payment");
                String idPago = pago.path("id").asText("");
                String estadoPago = pago.path("status").asText("");
                LocalDateTime fecha = fecha(cobro.path("debit_date"));
                if (fecha == null) fecha = fecha(cobro.path("date_created"));
                if (fecha == null) fecha = LocalDateTime.now();

                if ("approved".equals(estadoPago) && !idPago.isBlank()) {
                    BigDecimal monto = cobro.hasNonNull("transaction_amount")
                            ? cobro.get("transaction_amount").decimalValue() : debito.getMonto();
                    if (pagoService.registrarCobroAutomatico(debito.getUsuario(), debito.getPlan(), monto, idPago, fecha)) {
                        registrados++;
                    }
                    if (debito.getUltimoCobro() == null || fecha.isAfter(debito.getUltimoCobro())) {
                        debito.setUltimoCobro(fecha);
                    }
                } else if (("refunded".equals(estadoPago) || "charged_back".equals(estadoPago)) && !idPago.isBlank()
                        && pagoService.cobroAutomaticoSinAnular(idPago)) {
                    // Mercado Pago devolvió la plata de un cobro que acá sigue aprobado: lo tiene que anular el admin
                    debito.setUltimoRechazo(LocalDateTime.now());
                    debito.setDetalleRechazo(("refunded".equals(estadoPago) ? "Mercado Pago reembolsó" : "Hubo un contracargo sobre")
                            + " el cobro del " + TextoFechas.completa(fecha.toLocalDate()) + " (MP " + idPago
                            + "): anulá ese cobro en la caja");
                } else if ("rejected".equals(estadoPago)
                        && (debito.getUltimoRechazo() == null || fecha.isAfter(debito.getUltimoRechazo()))) {
                    debito.setUltimoRechazo(fecha);
                    debito.setDetalleRechazo(textoRechazo(pago.path("status_detail").asText("")));
                }
            }
            // Un cobro aprobado posterior al último rechazo apaga la alerta
            if (debito.getUltimoRechazo() != null && debito.getUltimoCobro() != null
                    && debito.getUltimoCobro().isAfter(debito.getUltimoRechazo())) {
                debito.setUltimoRechazo(null);
                debito.setDetalleRechazo(null);
            }
            // Red de seguridad: una adhesión que siguió vigente con el socio dado de baja (bajas anteriores a que la
            // baja del socio cancelara el débito). Los cobros que ya hizo Mercado Pago quedan registrados arriba
            if (debito.getUsuario().getEstado() == EstadoUsuario.CANCELADO && debito.getEstado() != EstadoDebito.CANCELADO) {
                try {
                    cancelarEnMercadoPago(debito);
                    marcarBaja(debito, null);
                    log.warn("Se dio de baja el débito automático {}: el socio {} está dado de baja", idDebito,
                            debito.getUsuario().getIdUsuario());
                } catch (RuntimeException e) {
                    log.warn("El socio {} está dado de baja y su débito automático {} sigue vigente: no se pudo dar de "
                            + "baja en Mercado Pago ({})", debito.getUsuario().getIdUsuario(), idDebito, e.getMessage());
                }
            }
            debito.setUltimaSincronizacion(LocalDateTime.now());
            debitoRepository.save(debito);
            return registrados;
        });
        return nuevos == null ? 0 : nuevos;
    }

    private void actualizarDesde(DebitoAutomatico debito, JsonNode suscripcion) {
        switch (suscripcion.path("status").asText("")) {
            case "authorized" -> debito.setEstado(EstadoDebito.ACTIVO);
            case "paused" -> debito.setEstado(EstadoDebito.PAUSADO);
            case "cancelled" -> {
                if (debito.getEstado() != EstadoDebito.CANCELADO) {
                    marcarBaja(debito, null); // la canceló el socio desde la app de Mercado Pago
                }
            }
            default -> { } // "pending": sigue esperando que el socio la autorice
        }
        LocalDateTime proximo = fecha(suscripcion.path("next_payment_date"));
        debito.setProximoCobro(proximo != null && debito.getEstado() == EstadoDebito.ACTIVO ? proximo.toLocalDate() : null);
        String medio = suscripcion.path("payment_method_id").asText("");
        if (!medio.isBlank()) {
            debito.setMedioPago(medio);
        }
    }

    // ---------- Auxiliares ----------

    private DebitoAutomatico baja(DebitoAutomatico debito, String emailQuien) {
        if (debito.getEstado() == EstadoDebito.CANCELADO) {
            throw new IllegalStateException("Ese débito automático ya está dado de baja");
        }
        // Si Mercado Pago no confirma la baja, se corta acá con una excepción y NO se marca la baja (seguiría cobrando)
        cancelarEnMercadoPago(debito);
        marcarBaja(debito, emailQuien);
        return debitoRepository.save(debito);
    }

    private void cancelarEnMercadoPago(DebitoAutomatico debito) {
        if (!estaEnMercadoPago(debito)) {
            return;
        }
        try {
            mercadoPago.cancelarSuscripcion(debito.getMpPreapprovalId());
        } catch (NoSuchElementException e) {
            log.info("La suscripción {} ya no existe en Mercado Pago", debito.getMpPreapprovalId());
        }
    }

    /**
     * Si la adhesión tiene una suscripción en Mercado Pago. Las de los datos de demostración (DatosDemo) tienen ids
     * "demo-...", que Mercado Pago no conoce: con una credencial real, sincronizarlas las daría de baja.
     */
    private static boolean estaEnMercadoPago(DebitoAutomatico debito) {
        String id = debito.getMpPreapprovalId();
        return id != null && !id.startsWith("demo-");
    }

    private void marcarBaja(DebitoAutomatico debito, String emailQuien) {
        debito.setEstado(EstadoDebito.CANCELADO);
        debito.setFechaBaja(LocalDateTime.now());
        debito.setBajaPor(usuarioPorEmail(emailQuien));
        debito.setProximoCobro(null);
    }

    // Mercado Pago cobra cada N meses: el plan tiene que durar 30 días o un múltiplo (60, 90...)
    private static int mesesDelPlan(Plan plan) {
        Integer dias = plan.getDuracionDias();
        if (dias == null || dias <= 0 || dias % 30 != 0 || dias / 30 > 12) {
            throw new IllegalArgumentException("El débito automático funciona con planes mensuales (30 días) o de "
                    + "varios meses exactos. El plan " + plan.getNombrePlan() + " dura " + dias + " días.");
        }
        return dias / 30;
    }

    // Fechas de Mercado Pago: "2026-10-11T10:30:00.000-04:00" → hora local del gimnasio
    private static LocalDateTime fecha(JsonNode nodo) {
        String texto = nodo == null ? "" : nodo.asText("");
        if (texto.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(texto).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // Motivo del rechazo en palabras simples (Mercado Pago informa códigos como cc_rejected_insufficient_amount)
    private static String textoRechazo(String detalle) {
        if (detalle.contains("insufficient")) return "Fondos insuficientes";
        if (detalle.contains("disabled")) return "La tarjeta está deshabilitada";
        if (detalle.contains("bad_filled") || detalle.contains("expired")) return "Datos de la tarjeta vencidos o incorrectos";
        if (detalle.contains("call_for_authorize")) return "El banco pide autorizar el pago";
        if (detalle.contains("high_risk") || detalle.contains("blacklist")) return "Rechazado por seguridad";
        if (detalle.contains("max_attempts")) return "Demasiados intentos";
        return "Rechazado por el banco o la billetera";
    }

    private Usuario usuarioPorEmail(String email) {
        return email == null ? null : usuarioRepository.findByEmail(email).orElse(null);
    }

    private DebitoAutomaticoDTO aDto(DebitoAutomatico d) {
        return DebitoAutomaticoDTO.builder()
                .idDebito(d.getIdDebito())
                .idSocio(d.getUsuario().getIdUsuario())
                .nombreSocio(d.getUsuario().getNombreCompleto())
                .dniSocio(d.getUsuario().getDni())
                .idPlan(d.getPlan().getIdPlan())
                .plan(d.getPlan().getNombrePlan())
                .monto(d.getMonto())
                .estado(d.getEstado().name())
                .linkAutorizacion(d.getEstado() == EstadoDebito.PENDIENTE_AUTORIZACION ? d.getLinkAutorizacion() : null)
                .emailPagador(d.getEmailPagador())
                .medioPago(d.getMedioPago())
                .fechaAlta(d.getFechaAlta())
                .creadoPor(d.getCreadoPor() != null ? d.getCreadoPor().getNombreCompleto() : null)
                .proximoCobro(d.getProximoCobro())
                .ultimoCobro(d.getUltimoCobro())
                .ultimoRechazo(d.getUltimoRechazo())
                .detalleRechazo(d.getDetalleRechazo())
                .fechaBaja(d.getFechaBaja())
                .ultimaSincronizacion(d.getUltimaSincronizacion())
                .build();
    }
}
