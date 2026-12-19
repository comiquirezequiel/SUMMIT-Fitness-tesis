package com.summit.backend.service;

import com.summit.backend.dto.CajaResumenDTO;
import com.summit.backend.dto.CobroRequestDTO;
import com.summit.backend.dto.FacturaResumenDTO;
import com.summit.backend.dto.PagoListadoDTO;
import com.summit.backend.dto.PresupuestoDTO;
import com.summit.backend.model.Descuento;
import com.summit.backend.model.EstadoPago;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.Rol;
import com.summit.backend.model.MetodoPago;
import com.summit.backend.model.PagoHistorial;
import com.summit.backend.model.Plan;
import com.summit.backend.model.ReglasMembresia;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.GastoRepository;
import com.summit.backend.repository.PagoHistorialRepository;
import com.summit.backend.repository.PlanRepository;
import com.summit.backend.repository.SuscripcionRepository;
import com.summit.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import static com.summit.backend.service.TextoMontos.pesos;

/**
 * Servicio de pagos.
 * Registra los cobros de recepción (en persona y con tarjeta por Mercado Pago, ver CobroConTarjetaService), los
 * confirma si quedaron "a verificar" y arma la caja.
 * Regla central: solo un pago APROBADO extiende la membresía y suma como ingreso.
 */
@Service
@RequiredArgsConstructor
public class PagoService {

    // Métodos en los que la plata puede no verse acreditada en el momento: pueden quedar "a verificar"
    private static final Set<MetodoPago> VERIFICABLES = EnumSet.of(MetodoPago.TRANSFERENCIA, MetodoPago.MERCADO_PAGO);
    // Un cobro a verificar de estos últimos días cuenta como cobro en curso: si ya incluye la matrícula no se la cobra
    // dos veces, y la lista de socios no ofrece cobrarle de nuevo. Uno más viejo sin resolver no cuenta (es un cobro
    // que quedó olvidado en la caja)
    public static final int DIAS_COBRO_A_VERIFICAR = 30;

    // Si al socio se le registró un cobro en estos últimos minutos, antes de registrarle otro se pide confirmación:
    // lo más probable es que dos puestos de recepción le estén cobrando lo mismo
    public static final int MINUTOS_COBRO_REPETIDO = 10;

    /** Al socio ya se le registró un cobro hace instantes: recepción tiene que confirmar que este es otro. */
    public static class CobroRepetidoException extends RuntimeException {
        public CobroRepetidoException(String mensaje) {
            super(mensaje);
        }
    }

    /** El total que vio recepción ya no es el que corresponde (cambió un precio, la matrícula o un descuento). */
    public static class TotalCambiadoException extends RuntimeException {
        public TotalCambiadoException(String mensaje) {
            super(mensaje);
        }
    }

    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

    private final PagoHistorialRepository pagoHistorialRepository;
    private final GastoRepository gastoRepository;
    private final UsuarioRepository usuarioRepository;
    private final PlanRepository planRepository;
    private final SuscripcionRepository suscripcionRepository;
    private final SuscripcionService suscripcionService;
    private final DescuentoService descuentoService;
    private final ReglasMembresiaService reglasMembresiaService;
    private final FacturacionService facturacionService;
    private final CandadoCajaService candadoCaja;

    // Hasta qué porcentaje del precio del plan puede descontar recepción con un "descuento especial"; por encima lo
    // tiene que cargar un administrador. 100 = sin tope
    @Value("${summit.cobros.descuento-recepcion-max:20}")
    private int descuentoMaximoRecepcion;

    /**
     * Detalle de un cobro antes de confirmarlo, con el mismo cálculo que registrarPago. Sin socio = socio nuevo
     * (el alta todavía no se guardó).
     */
    @Transactional(readOnly = true)
    public PresupuestoDTO presupuesto(CobroRequestDTO pedido) {
        return presupuesto(pedido, null);
    }

    /** Como el anterior, con quién cobra: a recepción se le aplica el tope de descuento. */
    @Transactional(readOnly = true)
    public PresupuestoDTO presupuesto(CobroRequestDTO pedido, String emailQuien) {
        Usuario socio = pedido.idUsuario() == null ? null : socioCobrable(pedido.idUsuario());
        return calcular(socio, planCobrable(pedido.idPlan()), pedido, usuarioPorEmail(emailQuien));
    }

    /**
     * Registra un cobro hecho en recepción. El total lo calcula el backend: precio del plan - descuento + matrícula.
     * Si la plata entró en el momento queda APROBADO y extiende la membresía. Si es una transferencia o un QR
     * que todavía no se ve acreditado (aVerificar), queda PENDIENTE y no extiende nada hasta que el admin lo confirme.
     * Es atómico: si falla la extensión de la suscripción, el pago no queda guardado.
     *
     * @throws TotalCambiadoException si el total que vio recepción (totalMostrado, obligatorio) ya no es el que
     *                                corresponde
     */
    @Transactional
    public PagoListadoDTO registrarPago(CobroRequestDTO pedido, String emailRegistrador) {
        return registrarPago(pedido, null, emailRegistrador);
    }

    /**
     * Como {@link #registrarPago(CobroRequestDTO, String)}, con la clave del intento de cobro: si ese intento ya quedó
     * registrado (se cortó la conexión antes de que el panel recibiera la respuesta y recepción reintentó), devuelve
     * ese pago sin registrar otro.
     */
    @Transactional
    public PagoListadoDTO registrarPago(CobroRequestDTO pedido, String clave, String emailRegistrador) {
        bloquearSocio(pedido.idUsuario());
        Optional<PagoListadoDTO> repetido = buscarPorClave(clave, pedido);
        if (repetido.isPresent()) {
            return repetido.get();
        }
        // Solo los cobros del panel (los que traen la clave del intento)
        if (clave != null && !clave.isBlank()) {
            controlarCobroRepetido(pedido);
        }
        MetodoPago metodoPago = metodoPago(pedido.metodoPago());
        if (metodoPago == MetodoPago.DEBITO_AUTOMATICO) {
            throw new IllegalArgumentException("Los débitos automáticos se registran solos cuando Mercado Pago confirma el cobro");
        }
        boolean aVerificar = pedido.aVerificar();
        if (aVerificar && !VERIFICABLES.contains(metodoPago)) {
            throw new IllegalArgumentException("Solo una transferencia o un pago con QR pueden quedar a verificar");
        }
        String comprobante = pedido.comprobante() == null ? "" : pedido.comprobante().trim();
        if (comprobante.length() > 50) {
            throw new IllegalArgumentException("El número de comprobante no puede superar los 50 caracteres");
        }
        PresupuestoDTO detalle = prepararCobro(pedido, emailRegistrador);
        if (aVerificar && detalle.total().signum() == 0) {
            throw new IllegalArgumentException("Un cobro sin monto no puede quedar a verificar");
        }
        return guardar(pedido, detalle, metodoPago, comprobante, aVerificar ? EstadoPago.PENDIENTE : EstadoPago.APROBADO,
                null, clave, emailRegistrador);
    }

    /** Si al socio le corresponde matrícula, por qué y cuánto (para el alta con débito automático). */
    public record MatriculaDTO(boolean corresponde, String motivo, BigDecimal monto) {
    }

    @Transactional(readOnly = true)
    public MatriculaDTO consultarMatricula(Long idSocio) {
        Matricula matricula = matricula(socioCobrable(idSocio));
        return new MatriculaDTO(matricula.corresponde(), matricula.motivo(), matricula.monto());
    }

    /**
     * Cobra solo la matrícula: el alta con débito automático, donde Mercado Pago cobra el primer mes (sin la matrícula)
     * cuando el socio autoriza. No extiende la membresía (la extiende ese primer débito) y, una vez cobrada, la
     * matrícula ya no vuelve a corresponder. El plan es el del débito (pedido.idPlan), para el comprobante. La plata
     * entra en el momento: no puede quedar a verificar ni cobrarse con tarjeta por Mercado Pago. Con la clave del
     * intento, como un cobro común: el mismo pedido repetido devuelve el que ya quedó registrado.
     *
     * @throws TotalCambiadoException si la matrícula que vio recepción (totalMostrado) ya no es la que corresponde
     */
    @Transactional
    public PagoListadoDTO registrarMatricula(CobroRequestDTO pedido, String clave, String emailRegistrador) {
        if (pedido.idUsuario() == null) {
            throw new IllegalArgumentException("Falta el socio");
        }
        bloquearSocio(pedido.idUsuario());
        Optional<PagoListadoDTO> repetido = buscarPorClave(clave, pedido);
        if (repetido.isPresent()) {
            return repetido.get();
        }
        MetodoPago metodoPago = metodoPago(pedido.metodoPago());
        if (metodoPago == MetodoPago.DEBITO_AUTOMATICO) {
            throw new IllegalArgumentException("Elegí cómo paga la matrícula en recepción");
        }
        if (pedido.aVerificar()) {
            throw new IllegalArgumentException("La matrícula se cobra en el momento: no puede quedar a verificar");
        }
        String comprobante = pedido.comprobante() == null ? "" : pedido.comprobante().trim();
        if (comprobante.length() > 50) {
            throw new IllegalArgumentException("El número de comprobante no puede superar los 50 caracteres");
        }
        Usuario socio = socioCobrable(pedido.idUsuario());
        Plan plan = planCobrable(pedido.idPlan());
        Matricula matricula = matricula(socio);
        if (!matricula.corresponde()) {
            throw new IllegalStateException("A " + socio.getNombreCompleto() + " ya no le corresponde matrícula");
        }
        if (pedido.totalMostrado() == null || pedido.totalMostrado().compareTo(matricula.monto()) != 0) {
            throw new TotalCambiadoException("La matrícula cambió: ahora es " + pesos(matricula.monto())
                    + ". Revisala y confirmá de nuevo");
        }
        LocalDateTime ahora = candadoCaja.tomar();
        PagoHistorial guardado = pagoHistorialRepository.save(PagoHistorial.builder()
                .usuario(socio)
                .plan(plan)
                .montoAbonado(matricula.monto())
                .metodoPago(metodoPago)
                .comprobanteNro(comprobante)
                .estadoPago(EstadoPago.APROBADO)
                .claveIdempotencia(clave == null || clave.isBlank() ? null : clave)
                .registradoPor(usuarioPorEmail(emailRegistrador))
                .matriculaMonto(matricula.monto())
                .soloMatricula(true)
                .fechaPago(ahora)
                .fechaAcreditacion(ahora)
                .build());
        facturacionService.encolarFactura(guardado);
        return aDtoConFactura(guardado);
    }

    /**
     * Avisa si al socio ya se le registró un cobro (aprobado o a verificar) en los últimos MINUTOS_COBRO_REPETIDO
     * minutos, salvo que recepción ya haya confirmado que este es otro (confirmarRepetido). Se llama con el socio
     * bloqueado: de dos puestos que cobran a la vez, el segundo ve el cobro del primero.
     *
     * @throws CobroRepetidoException con los datos del cobro anterior, para mostrarle a recepción
     */
    @Transactional(readOnly = true)
    public void controlarCobroRepetido(CobroRequestDTO pedido) {
        if (pedido.confirmarRepetido() || pedido.idUsuario() == null) {
            return;
        }
        pagoHistorialRepository.findFirstByUsuarioIdUsuarioAndEstadoPagoNotAndFechaPagoAfterOrderByFechaPagoDesc(
                pedido.idUsuario(), EstadoPago.RECHAZADO, LocalDateTime.now().minusMinutes(MINUTOS_COBRO_REPETIDO))
                .ifPresent(anterior -> {
                    throw new CobroRepetidoException("A este socio ya se le registró un cobro hace instantes: "
                            + pesos(anterior.getMontoAbonado()) + " por " + anterior.getPlan().getNombrePlan() + ", a las "
                            + anterior.getFechaPago().format(HORA)
                            + (anterior.getRegistradoPor() != null ? " (lo cobró " + anterior.getRegistradoPor().getNombreCompleto() + ")" : "")
                            + ". Si es otro cobro, confirmá de nuevo");
                });
    }

    /**
     * El cobro que ya dejó ese intento, si lo hay (clave null o vacía = sin clave: nunca hay). Se consulta antes de
     * calcular nada: después de registrarlo el total puede ser otro (por ejemplo, ya no corresponde la matrícula) y un
     * reintento parecería un cambio de precio.
     *
     * @throws IllegalArgumentException si la clave es de un cobro de otro socio, o es demasiado larga
     */
    @Transactional(readOnly = true)
    public Optional<PagoListadoDTO> buscarPorClave(String clave, CobroRequestDTO pedido) {
        if (clave == null || clave.isBlank()) {
            return Optional.empty();
        }
        if (clave.length() > 64) {
            throw new IllegalArgumentException("La clave del intento de cobro no es válida: volvé a abrir el cobro");
        }
        Optional<PagoHistorial> pago = pagoHistorialRepository.findByClaveIdempotencia(clave);
        if (pago.isPresent() && pedido != null && !pago.get().getUsuario().getIdUsuario().equals(pedido.idUsuario())) {
            throw new IllegalArgumentException("La clave del intento es de otro cobro: volvé a abrir el cobro");
        }
        return pago.map(this::aDtoConFactura);
    }

    /**
     * Calcula el cobro y lo controla contra el total que vio recepción, sin guardar nada (el cobro con tarjeta lo hace
     * antes de mandar el pago a Mercado Pago).
     *
     * @throws TotalCambiadoException si el total que vio recepción (totalMostrado, obligatorio) ya no es el que
     *                                corresponde
     */
    @Transactional(readOnly = true)
    public PresupuestoDTO prepararCobro(CobroRequestDTO pedido) {
        return prepararCobro(pedido, null);
    }

    /** Como el anterior, con quién cobra: a recepción se le aplica el tope de descuento. */
    @Transactional(readOnly = true)
    public PresupuestoDTO prepararCobro(CobroRequestDTO pedido, String emailRegistrador) {
        if (pedido.idUsuario() == null) {
            throw new IllegalArgumentException("Falta el socio");
        }
        PresupuestoDTO detalle = calcular(socioCobrable(pedido.idUsuario()), planCobrable(pedido.idPlan()), pedido,
                usuarioPorEmail(emailRegistrador));
        if (pedido.totalMostrado() == null) {
            throw new IllegalArgumentException("Falta el total que se le mostró a recepción: volvé a calcular el cobro");
        }
        if (pedido.totalMostrado().compareTo(detalle.total()) != 0) {
            throw new TotalCambiadoException("El total cambió: ahora es " + pesos(detalle.total())
                    + ". Revisá el detalle y confirmá de nuevo");
        }
        return detalle;
    }

    /**
     * Registra un cobro con tarjeta que Mercado Pago ya respondió: aprobado, entra como cualquier cobro; en proceso,
     * queda a verificar hasta que Mercado Pago lo acredite (CobroConTarjetaService). El monto es el del detalle con el
     * que se cobró. Si ese pago de Mercado Pago ya estaba registrado (el mismo pedido repetido), devuelve ese.
     */
    @Transactional
    public PagoListadoDTO registrarCobroConTarjeta(CobroRequestDTO pedido, PresupuestoDTO detalle, MetodoPago metodo,
                                                  String idMercadoPago, boolean aprobado, String clave,
                                                  String emailRegistrador) {
        bloquearSocio(pedido.idUsuario());
        return pagoHistorialRepository.findByMpPaymentId(idMercadoPago)
                .map(this::aDtoConFactura)
                .orElseGet(() -> guardar(pedido, detalle, metodo, "MP " + idMercadoPago,
                        aprobado ? EstadoPago.APROBADO : EstadoPago.PENDIENTE, idMercadoPago, clave, emailRegistrador));
    }

    // Guarda el cobro con su detalle; si entró aprobado, extiende la membresía. Siempre deja su factura en la cola
    private PagoListadoDTO guardar(CobroRequestDTO pedido, PresupuestoDTO detalle, MetodoPago metodoPago, String comprobante,
                                   EstadoPago estado, String mpPaymentId, String clave, String emailRegistrador) {
        Usuario usuario = buscarUsuario(pedido.idUsuario());
        Plan plan = buscarPlan(pedido.idPlan());
        PagoHistorial pago = PagoHistorial.builder()
                .usuario(usuario)
                .plan(plan)
                .montoAbonado(detalle.total())
                .metodoPago(metodoPago)
                .comprobanteNro(comprobante)
                .estadoPago(estado)
                .mpPaymentId(mpPaymentId)
                .claveIdempotencia(clave == null || clave.isBlank() ? null : clave)
                .registradoPor(usuarioPorEmail(emailRegistrador))
                .precioLista(detalle.precioLista())
                .descuentoNombre(detalle.descuentoNombre())
                .descuentoMonto(detalle.descuentoNombre() != null ? detalle.descuentoMonto() : null)
                .matriculaMonto(!detalle.matriculaCorresponde() ? null
                        : detalle.matriculaBonificada() ? BigDecimal.ZERO : detalle.matriculaMonto())
                .build();
        if (pago.getEstadoPago() == EstadoPago.APROBADO) {
            // Con el candado de la caja: la hora del cobro es posterior a cualquier cierre que se esté haciendo
            LocalDateTime ahora = candadoCaja.tomar();
            pago.setFechaPago(ahora);
            pago.setFechaAcreditacion(ahora);
            pago.setVenceMembresia(suscripcionService.extenderOcrearSuscripcion(usuario, plan).getFechaVencimiento());
        }
        PagoHistorial guardado = pagoHistorialRepository.save(pago);
        facturacionService.encolarFactura(guardado);
        return aDtoConFactura(guardado);
    }

    /**
     * El admin confirma (o rechaza) un pago que quedó "a verificar".
     * Recién al aprobarlo se extiende la membresía. Queda registrado quién lo verificó y cuándo.
     */
    @Transactional
    public PagoListadoDTO verificarPago(Long idPago, boolean aprobado, String emailVerificador) {
        PagoHistorial pago = pagoHistorialRepository.findParaActualizar(idPago)
                .orElseThrow(() -> new NoSuchElementException("No existe el pago " + idPago));
        if (pago.getEstadoPago() != EstadoPago.PENDIENTE) {
            throw new IllegalStateException("Ese pago ya fue " +
                    (pago.getEstadoPago() == EstadoPago.APROBADO ? "aprobado" : "rechazado"));
        }
        pago.setEstadoPago(aprobado ? EstadoPago.APROBADO : EstadoPago.RECHAZADO);
        pago.setVerificadoPor(usuarioPorEmail(emailVerificador));
        pago.setFechaVerificacion(LocalDateTime.now());
        if (aprobado) {
            // Entra en la caja ahora, que es cuando se confirmó, y no el día en que se cargó
            pago.setFechaAcreditacion(candadoCaja.tomar());
            pago.setVenceMembresia(suscripcionService.extenderOcrearSuscripcion(pago.getUsuario(), pago.getPlan())
                    .getFechaVencimiento());
        }
        PagoHistorial guardado = pagoHistorialRepository.save(pago);
        facturacionService.encolarFactura(guardado);
        return aDtoConFactura(guardado);
    }

    /**
     * Cobro mensual confirmado por Mercado Pago (débito automático): entra APROBADO y extiende la membresía.
     * El id de Mercado Pago es único: si ese cobro ya se registró, no hace nada y devuelve false
     * (la sincronización puede ver el mismo cobro muchas veces).
     */
    @Transactional
    public boolean registrarCobroAutomatico(Usuario usuario, Plan plan, BigDecimal monto, String mpPaymentId,
                                            LocalDateTime fechaCobro) {
        if (pagoHistorialRepository.existsByMpPaymentId(mpPaymentId)) {
            return false;
        }
        // fechaPago es la del cobro en Mercado Pago; a la caja entra ahora, que es cuando el sistema se entera
        LocalDateTime ahora = candadoCaja.tomar();
        facturacionService.encolarFactura(pagoHistorialRepository.save(PagoHistorial.builder()
                .fechaAcreditacion(ahora)
                .usuario(usuario)
                .plan(plan)
                .montoAbonado(monto)
                .metodoPago(MetodoPago.DEBITO_AUTOMATICO)
                .comprobanteNro("MP " + mpPaymentId)
                .estadoPago(EstadoPago.APROBADO)
                .mpPaymentId(mpPaymentId)
                .fechaPago(fechaCobro)
                .venceMembresia(suscripcionService.extenderOcrearSuscripcion(usuario, plan).getFechaVencimiento())
                .build()));
        return true;
    }

    /** true si ese cobro de Mercado Pago está registrado, aprobado y sin anular. */
    @Transactional(readOnly = true)
    public boolean cobroAutomaticoSinAnular(String mpPaymentId) {
        return pagoHistorialRepository.findByMpPaymentId(mpPaymentId)
                .filter(p -> p.getEstadoPago() == EstadoPago.APROBADO && !p.isAnulado())
                .isPresent();
    }

    /**
     * El admin anula un cobro aprobado que se cargó por error (monto, socio o plan equivocado). El cobro queda en el
     * historial, tachado, con quién lo anuló y por qué; se le devuelven a la membresía los días que había sumado; en
     * la caja resta en el turno abierto (un cierre ya hecho no cambia) y, si tenía factura autorizada, se pide su nota
     * de crédito. Un cobro "a verificar" no se anula: se rechaza.
     */
    @Transactional
    public PagoListadoDTO anularPago(Long idPago, String motivo, String emailAdmin) {
        String limpio = motivo == null ? "" : motivo.trim();
        if (limpio.length() < 5 || limpio.length() > 200) {
            throw new IllegalArgumentException("Escribí por qué se anula el cobro (entre 5 y 200 caracteres)");
        }
        PagoHistorial pago = pagoHistorialRepository.findParaActualizar(idPago)
                .orElseThrow(() -> new NoSuchElementException("No existe el pago " + idPago));
        if (pago.getEstadoPago() != EstadoPago.APROBADO) {
            throw new IllegalStateException(pago.getEstadoPago() == EstadoPago.PENDIENTE
                    ? "Ese cobro todavía está a verificar: no se anula, se rechaza" : "Ese cobro fue rechazado: no hay nada que anular");
        }
        if (pago.isAnulado()) {
            throw new IllegalStateException("Ese cobro ya estaba anulado");
        }
        // Primero la factura: si todavía se está procesando, no se anula nada
        facturacionService.anularFacturaDe(pago, limpio, emailAdmin);
        LocalDateTime ahora = candadoCaja.tomar();
        // La matrícula cobrada aparte no había extendido la membresía: no hay días que devolver
        LocalDate vence = pago.isSoloMatricula() ? null
                : suscripcionService.quitarDias(pago.getUsuario(), pago.getPlan().getDuracionDias());
        pago.setAnulado(true);
        pago.setAnuladoPor(usuarioPorEmail(emailAdmin));
        pago.setFechaAnulacion(ahora);
        pago.setMotivoAnulacion(limpio);
        pago.setVenceMembresia(vence);
        return aDtoConFactura(pagoHistorialRepository.save(pago));
    }

    /**
     * Historial de pagos de un socio ordenado por fecha descendente.
     */
    @Transactional(readOnly = true)
    public List<PagoListadoDTO> historialPorSocio(Long idUsuario) {
        return conFacturas(pagoHistorialRepository.findByUsuarioIdUsuarioOrderByFechaPagoDesc(idUsuario).stream()
                .map(this::aDto)
                .toList());
    }

    /**
     * Listado de caja paginado (el orden lo define el Pageable, por defecto el más reciente primero).
     * Con estado, filtra (ej. PENDIENTE = los que faltan verificar).
     */
    @Transactional(readOnly = true)
    public Page<PagoListadoDTO> listar(EstadoPago estado, Pageable pageable) {
        Page<PagoHistorial> pagos = estado == null
                ? pagoHistorialRepository.findAll(pageable)
                : pagoHistorialRepository.findByEstadoPago(estado, pageable);
        Map<Long, FacturaResumenDTO> facturas = facturacionService.resumenes(pagos.map(PagoHistorial::getIdPago).getContent());
        return pagos.map(p -> aDto(p).toBuilder().factura(facturas.get(p.getIdPago())).build());
    }

    // Le agrega a cada cobro su factura electrónica (una sola consulta para toda la lista)
    private List<PagoListadoDTO> conFacturas(List<PagoListadoDTO> lista) {
        Map<Long, FacturaResumenDTO> facturas = facturacionService.resumenes(lista.stream().map(PagoListadoDTO::idPago).toList());
        return lista.stream().map(p -> p.toBuilder().factura(facturas.get(p.idPago())).build()).toList();
    }

    private PagoListadoDTO aDtoConFactura(PagoHistorial p) {
        return conFacturas(List.of(aDto(p))).get(0);
    }

    public CajaResumenDTO resumen() {
        LocalDate hoy = LocalDate.now();
        LocalDateTime inicioDia = hoy.atStartOfDay();
        LocalDateTime inicioMes = hoy.withDayOfMonth(1).atStartOfDay();

        // Lo acreditado menos lo anulado, cada cosa en su fecha (igual que el turno de caja)
        LocalDateTime sinFin = hoy.plusYears(100).atStartOfDay();
        Map<String, BigDecimal> porMetodo = new LinkedHashMap<>();
        for (Object[] fila : pagoHistorialRepository.aprobadosPorMetodoEntre(inicioDia, sinFin)) {
            porMetodo.put(((MetodoPago) fila[0]).name(), (BigDecimal) fila[1]);
        }
        BigDecimal anuladoHoy = BigDecimal.ZERO;
        for (Object[] fila : pagoHistorialRepository.anuladosPorMetodoEntre(inicioDia, sinFin)) {
            porMetodo.merge(((MetodoPago) fila[0]).name(), ((BigDecimal) fila[1]).negate(), BigDecimal::add);
            anuladoHoy = anuladoHoy.add((BigDecimal) fila[1]);
        }
        BigDecimal anuladoMes = pagoHistorialRepository.anuladosPorMetodoEntre(inicioMes, sinFin).stream()
                .map(fila -> (BigDecimal) fila[1]).reduce(BigDecimal.ZERO, BigDecimal::add);

        return CajaResumenDTO.builder()
                .ingresosHoy(pagoHistorialRepository.sumarDesde(inicioDia).subtract(anuladoHoy))
                .cobrosHoy(pagoHistorialRepository.countByEstadoPagoAndFechaAcreditacionGreaterThanEqual(EstadoPago.APROBADO, inicioDia))
                .ingresosHoyPorMetodo(porMetodo)
                .ingresosMes(pagoHistorialRepository.sumarDesde(inicioMes).subtract(anuladoMes))
                .cobrosMes(pagoHistorialRepository.countByEstadoPagoAndFechaAcreditacionGreaterThanEqual(EstadoPago.APROBADO, inicioMes))
                .pendientesVerificar(pagoHistorialRepository.countByEstadoPago(EstadoPago.PENDIENTE))
                .montoPendienteVerificar(pagoHistorialRepository.sumarPorEstado(EstadoPago.PENDIENTE))
                .egresosHoy(gastoRepository.sumarDesde(inicioDia))
                .gastosHoy(gastoRepository.countByAnuladoFalseAndFechaGreaterThanEqual(inicioDia))
                .egresosMes(gastoRepository.sumarDesde(inicioMes))
                .build();
    }

    PagoListadoDTO aDto(PagoHistorial p) {
        return PagoListadoDTO.builder()
                .idPago(p.getIdPago())
                .fechaPago(p.getFechaPago())
                .idSocio(p.getUsuario().getIdUsuario())
                .nombreSocio(p.getUsuario().getNombreCompleto())
                .dniSocio(p.getUsuario().getDni())
                .telefonoSocio(p.getUsuario().getTelefono())
                .plan(p.isSoloMatricula() ? "Matrícula" : p.getPlan().getNombrePlan())
                .soloMatricula(p.isSoloMatricula())
                .monto(p.getMontoAbonado())
                .metodoPago(p.getMetodoPago().name())
                .comprobante(p.getComprobanteNro())
                .estado(p.getEstadoPago().name())
                .registradoPor(p.getRegistradoPor() != null ? p.getRegistradoPor().getNombreCompleto() : null)
                .verificadoPor(p.getVerificadoPor() != null ? p.getVerificadoPor().getNombreCompleto() : null)
                .fechaVerificacion(p.getFechaVerificacion())
                .precioLista(p.getPrecioLista())
                .descuentoNombre(p.getDescuentoNombre())
                .descuentoMonto(p.getDescuentoMonto())
                .matriculaMonto(p.getMatriculaMonto())
                .venceMembresia(p.getVenceMembresia())
                .anulado(p.isAnulado())
                .anuladoPor(p.getAnuladoPor() != null ? p.getAnuladoPor().getNombreCompleto() : null)
                .fechaAnulacion(p.getFechaAnulacion())
                .motivoAnulacion(p.getMotivoAnulacion())
                .build();
    }

    // Precio del plan - descuento (uno del catálogo o uno especial con motivo) + matrícula si corresponde
    private PresupuestoDTO calcular(Usuario socio, Plan plan, CobroRequestDTO pedido, Usuario quien) {
        BigDecimal precio = plan.getPrecioBase().setScale(2, RoundingMode.HALF_UP);
        CobroRequestDTO.DescuentoEspecial especial = pedido.descuentoEspecial();
        if (pedido.idDescuento() != null && especial != null) {
            throw new IllegalArgumentException("Elegí un descuento del listado o uno especial, no los dos");
        }
        Long idDescuento = null;
        String descuentoNombre = null;
        BigDecimal descuentoMonto = BigDecimal.ZERO.setScale(2);
        if (pedido.idDescuento() != null) {
            Descuento descuento = descuentoService.activo(pedido.idDescuento());
            idDescuento = descuento.getIdDescuento();
            descuentoNombre = descuento.getNombre();
            descuentoMonto = DescuentoService.montoSobre(descuento, precio);
        } else if (especial != null) {
            String motivo = especial.motivo() == null ? "" : especial.motivo().trim();
            if (motivo.length() < 3) {
                throw new IllegalArgumentException("Escribí el motivo del descuento especial (queda registrado)");
            }
            if (motivo.length() > 100) {
                throw new IllegalArgumentException("El motivo del descuento no puede superar los 100 caracteres");
            }
            BigDecimal monto = especial.monto();
            if (monto == null || monto.signum() <= 0) {
                throw new IllegalArgumentException("El descuento especial tiene que ser mayor a cero");
            }
            if (monto.compareTo(precio) > 0) {
                throw new IllegalArgumentException("El descuento no puede superar el precio del plan (" + pesos(precio) + ")");
            }
            // Un descuento grande (hasta el 100 %: un cobro de $0 que igual extiende la membresía) lo autoriza un admin
            BigDecimal tope = precio.multiply(BigDecimal.valueOf(descuentoMaximoRecepcion))
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.DOWN);
            if (quien != null && quien.getRol() != Rol.ADMIN && descuentoMaximoRecepcion < 100 && monto.compareTo(tope) > 0) {
                throw new IllegalArgumentException("Recepción puede hacer un descuento especial de hasta el "
                        + descuentoMaximoRecepcion + " % del plan (" + pesos(tope) + "). Uno mayor lo tiene que cargar un administrador");
            }
            descuentoNombre = "Especial: " + motivo;
            descuentoMonto = monto.setScale(2, RoundingMode.HALF_UP);
        }

        Matricula matricula = matricula(socio);
        boolean bonificada = matricula.corresponde() && pedido.bonificarMatricula();
        BigDecimal matriculaCobrada = matricula.corresponde() && !bonificada ? matricula.monto() : BigDecimal.ZERO;
        return PresupuestoDTO.builder()
                .idPlan(plan.getIdPlan())
                .plan(plan.getNombrePlan())
                .precioLista(precio)
                .idDescuento(idDescuento)
                .descuentoNombre(descuentoNombre)
                .descuentoMonto(descuentoMonto)
                .matriculaCorresponde(matricula.corresponde())
                .matriculaMotivo(matricula.motivo())
                .matriculaMonto(matricula.monto())
                .matriculaBonificada(bonificada)
                .total(precio.subtract(descuentoMonto).add(matriculaCobrada).setScale(2, RoundingMode.HALF_UP))
                .build();
    }

    private record Matricula(boolean corresponde, String motivo, BigDecimal monto) {}

    /**
     * Si corresponde cobrarle matrícula a un socio (null = socio nuevo): en la primera inscripción, y otra vez si
     * estuvo más días sin cuota que los de las reglas de membresía.
     */
    private Matricula matricula(Usuario socio) {
        ReglasMembresia reglas = reglasMembresiaService.obtener();
        BigDecimal monto = reglas.getMatriculaMonto().setScale(2, RoundingMode.HALF_UP);
        Matricula noCorresponde = new Matricula(false, null, monto);
        if (monto.signum() <= 0) {
            return noCorresponde;
        }
        if (socio == null) {
            return new Matricula(true, "Inscripción", monto);
        }
        // Ya la resolvió (cobrada o bonificada) un cobro reciente que quedó a verificar: no se cobra dos veces
        if (pagoHistorialRepository.existsByUsuarioIdUsuarioAndEstadoPagoAndMatriculaMontoIsNotNullAndFechaPagoAfter(
                socio.getIdUsuario(), EstadoPago.PENDIENTE, LocalDateTime.now().minusDays(DIAS_COBRO_A_VERIFICAR))) {
            return noCorresponde;
        }
        LocalDate ultimoVencimiento = suscripcionRepository.ultimoVencimiento(socio.getIdUsuario());
        // Ya la pagó aparte (alta con débito automático) después de su último vencimiento, o sin haber tenido cuota
        LocalDateTime desde = ultimoVencimiento == null ? LocalDateTime.of(2000, 1, 1, 0, 0) : ultimoVencimiento.atStartOfDay();
        if (pagoHistorialRepository.existsByUsuarioIdUsuarioAndSoloMatriculaTrueAndEstadoPagoAndAnuladoFalseAndFechaPagoAfter(
                socio.getIdUsuario(), EstadoPago.APROBADO, desde)) {
            return noCorresponde;
        }
        if (ultimoVencimiento == null) {
            return new Matricula(true, "Inscripción", monto);
        }
        long sinCuota = ChronoUnit.DAYS.between(ultimoVencimiento, LocalDate.now());
        int limite = reglas.getMatriculaReinscripcionDias();
        if (limite > 0 && sinCuota > limite) {
            return new Matricula(true, "Reinscripción: estuvo " + sinCuota + " días sin cuota (venció el "
                    + TextoFechas.completa(ultimoVencimiento) + ")", monto);
        }
        return noCorresponde;
    }

    // Lo primero de la transacción que registra un cobro: un pedido igual al mismo tiempo espera acá a que este termine
    // y recién después busca si el cobro ya está (así lo encuentra, en lugar de registrar otro)
    private void bloquearSocio(Long idUsuario) {
        if (idUsuario != null) {
            usuarioRepository.findParaActualizar(idUsuario);
        }
    }

    private Usuario buscarUsuario(Long idUsuario) {
        return usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new NoSuchElementException("Usuario no encontrado"));
    }

    // Para un cobro nuevo: tiene que ser un socio que no esté dado de baja, y un plan que se siga vendiendo. (Un cobro
    // que Mercado Pago ya hizo se registra igual: por eso guardar() no pasa por acá)
    private Usuario socioCobrable(Long idUsuario) {
        Usuario usuario = buscarUsuario(idUsuario);
        if (usuario.getRol() != Rol.SOCIO) {
            throw new IllegalArgumentException(usuario.getNombreCompleto() + " es del personal, no un socio: no se le cobra una membresía");
        }
        if (usuario.getEstado() == EstadoUsuario.CANCELADO) {
            throw new IllegalArgumentException("El socio está dado de baja: reactivalo desde su ficha antes de cobrarle");
        }
        return usuario;
    }

    private Plan planCobrable(Long idPlan) {
        Plan plan = buscarPlan(idPlan);
        if (Boolean.FALSE.equals(plan.getActivo())) {
            throw new IllegalArgumentException("El plan " + plan.getNombrePlan() + " está desactivado: elegí otro");
        }
        return plan;
    }

    private Plan buscarPlan(Long idPlan) {
        if (idPlan == null) {
            throw new IllegalArgumentException("Elegí un plan");
        }
        return planRepository.findById(idPlan)
                .orElseThrow(() -> new NoSuchElementException("Plan no encontrado"));
    }

    private static MetodoPago metodoPago(String valor) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalArgumentException("Elegí el medio de pago");
        }
        try {
            return MetodoPago.valueOf(valor.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Medio de pago desconocido: " + valor);
        }
    }

    // El empleado logueado (por el email del token); null si no se encuentra
    private Usuario usuarioPorEmail(String email) {
        return email == null ? null : usuarioRepository.findByEmail(email).orElse(null);
    }
}
