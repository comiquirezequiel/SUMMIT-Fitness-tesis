package com.summit.backend.service;

import com.summit.backend.dto.CobroConTarjetaDTO;
import com.summit.backend.dto.CobroRequestDTO;
import com.summit.backend.dto.PagoListadoDTO;
import com.summit.backend.dto.PresupuestoDTO;
import com.summit.backend.mercadopago.PasarelaTarjeta;
import com.summit.backend.model.EstadoIntento;
import com.summit.backend.model.EstadoPago;
import com.summit.backend.model.IntentoCobroTarjeta;
import com.summit.backend.model.MetodoPago;
import com.summit.backend.model.PagoHistorial;
import com.summit.backend.repository.PagoHistorialRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;

/**
 * Cobro con tarjeta en recepción por Mercado Pago. El orden importa: primero se calcula el cobro y se controla contra
 * el total que vio recepción (como cualquier cobro), recién después se cobra en Mercado Pago, y al final se registra
 * con el id de Mercado Pago (que no se repite). Si Mercado Pago lo rechaza no se registra nada; si lo deja en proceso,
 * queda a verificar y una tarea lo confirma sola cuando se acredita (sin exponer el sistema a internet).
 * Antes de cobrar queda constancia del intento (IntentoCobroTarjeta): si Mercado Pago toma el pago y el registro falla,
 * se registra en el reintento de recepción o, si no reintenta, lo hace sola la misma tarea.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CobroConTarjetaService {

    // Qué le dice recepción al socio según el motivo del rechazo (status_detail de Mercado Pago)
    private static final Map<String, String> MOTIVOS = Map.of(
            "cc_rejected_insufficient_amount", "la tarjeta no tiene fondos suficientes",
            "cc_rejected_bad_filled_security_code", "el código de seguridad es incorrecto",
            "cc_rejected_bad_filled_date", "la fecha de vencimiento es incorrecta",
            "cc_rejected_bad_filled_card_number", "el número de tarjeta es incorrecto",
            "cc_rejected_bad_filled_other", "hay un dato de la tarjeta mal cargado",
            "cc_rejected_call_for_authorize", "el banco pide que el titular autorice el pago (llamando al banco)",
            "cc_rejected_card_disabled", "la tarjeta está inhabilitada: el titular tiene que activarla",
            "cc_rejected_duplicated_payment", "ya hay un pago igual hecho recién",
            "cc_rejected_max_attempts", "se superó la cantidad de intentos: probá con otra tarjeta",
            "cc_rejected_high_risk", "Mercado Pago lo rechazó por seguridad: probá con otra tarjeta o medio de pago");

    // Un intento sin registrar se concilia solo recién después de este rato: antes puede ser un cobro en curso
    private static final int MINUTOS_PARA_CONCILIAR = 2;

    private final PagoService pagoService;
    private final IntentosCobroService intentos;
    private final PasarelaTarjeta pasarela;
    private final PagoHistorialRepository pagoHistorialRepository;

    /** Mercado Pago rechazó la tarjeta: no se registró nada. El mensaje es para mostrarle a recepción. */
    public static class TarjetaRechazadaException extends RuntimeException {
        public TarjetaRechazadaException(String mensaje) {
            super(mensaje);
        }
    }

    /**
     * Mercado Pago tomó el pago (aprobado o en proceso) pero no se pudo guardar. Con el mismo intento (la misma clave)
     * se registra sin cobrar otra vez.
     */
    public static class CobradoSinRegistrarException extends RuntimeException {
        public CobradoSinRegistrarException(String mensaje) {
            super(mensaje);
        }
    }

    /**
     * Cobra con la tarjeta y registra el pago (aprobado, o a verificar si quedó en proceso).
     *
     * @throws PagoService.TotalCambiadoException si el total que vio recepción ya no es el que corresponde (no se
     *                                            llega a cobrar)
     * @throws TarjetaRechazadaException          si Mercado Pago rechazó la tarjeta
     */
    public PagoListadoDTO cobrar(CobroConTarjetaDTO pedido, String emailRegistrador) {
        if (pedido.cobro() == null || pedido.tarjeta() == null || blanco(pedido.tarjeta().token())) {
            throw new IllegalArgumentException("Faltan los datos de la tarjeta: cargala de nuevo");
        }
        if (blanco(pedido.idempotencia()) || pedido.idempotencia().length() > 64) {
            throw new IllegalArgumentException("Falta la clave del intento de cobro: volvé a abrir el cobro");
        }
        // Lo primero: si este intento ya quedó registrado (se cortó la conexión y recepción reintentó), es ese pago. Va
        // antes de calcular el cobro, porque después de registrarlo el total puede ser otro (ya no corresponde la
        // matrícula) y el reintento parecería un cambio de precio: recepción volvería a cobrar
        Optional<PagoListadoDTO> repetido = pagoService.buscarPorClave(pedido.idempotencia(), pedido.cobro());
        if (repetido.isPresent()) {
            return repetido.get();
        }
        // Un intento que Mercado Pago ya tomó y no se llegó a registrar (falló el guardado): se registra con lo que se
        // calculó aquella vez, sin cobrar de nuevo ni recalcular
        IntentoCobroTarjeta previo = intentos.buscar(pedido.idempotencia()).orElse(null);
        if (previo != null && previo.getEstado() == EstadoIntento.ABIERTO && previo.getMpPaymentId() != null) {
            CobroRequestDTO cobroPrevio = intentos.pedido(previo);
            if (!cobroPrevio.idUsuario().equals(pedido.cobro().idUsuario())) {
                throw new IllegalArgumentException("La clave del intento es de otro cobro: volvé a abrir el cobro");
            }
            PasarelaTarjeta.Resultado resultado = pasarela.consultar(previo.getMpPaymentId());
            if (resultado.rechazado()) {
                intentos.anotarResultado(previo.getIdIntento(), resultado);
                throw rechazada(resultado);
            }
            return registrar(previo.getIdIntento(), cobroPrevio, intentos.detalle(previo), resultado, previo.getClave(),
                    previo.getRegistradoPorEmail());
        }

        PresupuestoDTO detalle = pagoService.prepararCobro(pedido.cobro(), emailRegistrador);
        pagoService.controlarCobroRepetido(pedido.cobro());
        // Constancia del cobro antes de mandarlo a Mercado Pago: si después no se puede registrar, queda con qué hacerlo
        Long idIntento = intentos.abrir(pedido.idempotencia(), pedido.cobro(), detalle, emailRegistrador).getIdIntento();
        PasarelaTarjeta.Resultado resultado = pasarela.cobrar(detalle.total(), pedido.tarjeta(),
                "SUMMIT - " + detalle.plan(), pedido.idempotencia());
        try {
            intentos.anotarResultado(idIntento, resultado);
        } catch (RuntimeException e) {
            log.error("No se pudo anotar que Mercado Pago respondió {} (pago {}) al intento {}", resultado.estado(),
                    resultado.id(), idIntento, e);
        }
        if (resultado.rechazado()) {
            throw rechazada(resultado);
        }
        return registrar(idIntento, pedido.cobro(), detalle, resultado, pedido.idempotencia(), emailRegistrador);
    }

    // Registra el pago que Mercado Pago ya tomó y cierra su intento
    private PagoListadoDTO registrar(Long idIntento, CobroRequestDTO cobro, PresupuestoDTO detalle,
                                     PasarelaTarjeta.Resultado resultado, String clave, String emailRegistrador) {
        PagoListadoDTO pago;
        try {
            pago = pagoService.registrarCobroConTarjeta(cobro, detalle, resultado.metodo(), resultado.id(),
                    resultado.aprobado(), clave, emailRegistrador);
        } catch (RuntimeException e) {
            throw sinRegistrar(resultado, e);
        }
        try {
            intentos.cerrar(idIntento, pago.idPago());
        } catch (RuntimeException e) {
            // El pago quedó registrado: la conciliación cierra el intento después
            log.warn("No se pudo cerrar el intento de cobro {} (el pago {} sí quedó registrado)", idIntento, pago.idPago(), e);
        }
        return pago;
    }

    private static TarjetaRechazadaException rechazada(PasarelaTarjeta.Resultado resultado) {
        return new TarjetaRechazadaException("Mercado Pago rechazó el pago: "
                + MOTIVOS.getOrDefault(resultado.detalle(), "probá con otra tarjeta o con otro medio de pago"));
    }

    /**
     * Registra solos los cobros que Mercado Pago tomó y no quedaron registrados (falló el guardado y recepción no
     * reintentó). antesDe: solo los intentos abiertos antes de ese momento, para no cruzarse con un cobro en curso.
     *
     * @return cuántos se registraron
     */
    public int conciliarIntentos(LocalDateTime antesDe) {
        int registrados = 0;
        for (IntentoCobroTarjeta intento : intentos.sinRegistrar(antesDe)) {
            try {
                PasarelaTarjeta.Resultado resultado = pasarela.consultar(intento.getMpPaymentId());
                if (resultado.rechazado()) {
                    intentos.anotarResultado(intento.getIdIntento(), resultado);
                    continue;
                }
                PagoListadoDTO pago = registrar(intento.getIdIntento(), intentos.pedido(intento), intentos.detalle(intento),
                        resultado, intento.getClave(), intento.getRegistradoPorEmail());
                registrados++;
                log.warn("Se registró solo el cobro con tarjeta {} de Mercado Pago, que había quedado sin registrar: pago {}",
                        intento.getMpPaymentId(), pago.idPago());
            } catch (RuntimeException e) {
                log.error("SIGUE SIN REGISTRAR el cobro con tarjeta {} de Mercado Pago (intento {}): {}",
                        intento.getMpPaymentId(), intento.getIdIntento(), e.getMessage());
            }
        }
        return registrados;
    }

    // La tarjeta ya se cobró y el pago no quedó guardado: queda en el registro con el id de Mercado Pago, y recepción
    // tiene que reintentar el mismo cobro (con la misma clave, Mercado Pago devuelve ese pago y no cobra otra vez)
    private static CobradoSinRegistrarException sinRegistrar(PasarelaTarjeta.Resultado resultado, RuntimeException causa) {
        log.error("COBRADO EN MERCADO PAGO SIN REGISTRAR: pago {} ({})", resultado.id(), resultado.estado(), causa);
        return new CobradoSinRegistrarException("Mercado Pago ya tomó el pago (nro. " + resultado.id() + ") pero no se "
                + "pudo registrar. No cobres por otro medio ni cierres esta ventana: esperá un momento y volvé a "
                + "confirmar, no se cobra de nuevo");
    }

    /**
     * Registra los cobros que Mercado Pago tomó y quedaron sin registrar, y pregunta por los que quedaron en proceso: el
     * acreditado se aprueba y el rechazado, también.
     */
    @Scheduled(fixedDelayString = "${summit.pagos.tarjeta.revisar-ms:300000}", initialDelay = 60000)
    public void revisarEnProceso() {
        if (!pasarela.habilitada()) {
            return;
        }
        conciliarIntentos(LocalDateTime.now().minusMinutes(MINUTOS_PARA_CONCILIAR));
        for (PagoHistorial pago : pagoHistorialRepository.findByEstadoPagoAndMpPaymentIdNotNullAndMetodoPagoIn(
                EstadoPago.PENDIENTE, EnumSet.of(MetodoPago.TARJETA_CREDITO, MetodoPago.TARJETA_DEBITO))) {
            try {
                PasarelaTarjeta.Resultado resultado = pasarela.consultar(pago.getMpPaymentId());
                if (resultado.aprobado() || resultado.rechazado()) {
                    pagoService.verificarPago(pago.getIdPago(), resultado.aprobado(), null);
                }
            } catch (RuntimeException e) {
                log.warn("No se pudo revisar el pago con tarjeta {} en Mercado Pago: {}", pago.getMpPaymentId(), e.getMessage());
            }
        }
    }

    private static boolean blanco(String texto) {
        return texto == null || texto.isBlank();
    }
}
