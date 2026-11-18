package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.CobroConTarjetaDTO;
import com.summit.backend.dto.PagoListadoDTO;
import com.summit.backend.mercadopago.PasarelaTarjeta;
import com.summit.backend.model.EstadoIntento;
import com.summit.backend.model.IntentoCobroTarjeta;
import com.summit.backend.model.Plan;
import com.summit.backend.model.ReglasMembresia;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.PagoHistorialRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cobro con tarjeta (CobroConTarjetaService) contra el simulador de Mercado Pago: el titular de la tarjeta de prueba
 * decide el resultado, como en Mercado Pago (APRO aprueba, CONT queda en proceso, FUND rechaza...).
 */
class CobroConTarjetaTest extends PruebaIntegracion {

    @Autowired CobroConTarjetaService tarjetas;
    @Autowired PagoService pagos;
    @Autowired PagoHistorialRepository pagoHistorialRepository;
    @Autowired ReglasMembresiaService reglas;
    @Autowired IntentosCobroService intentos;
    @Autowired PasarelaTarjeta pasarela;

    private static CobroConTarjetaDTO conTarjeta(Usuario socio, Plan plan, int totalMostrado, String titular, String clave) {
        return new CobroConTarjetaDTO(cobro(socio, plan, totalMostrado),
                new CobroConTarjetaDTO.Tarjeta("SIM-" + titular + "-" + UUID.randomUUID(), "visa", null, 1,
                        "socio@summit.com", "DNI", "30111222"),
                clave);
    }

    private long pagosDe(Usuario socio) {
        return pagos.historialPorSocio(socio.getIdUsuario()).size();
    }

    @Test
    void unaTarjetaAprobadaRegistraElCobroYExtiendeLaMembresia() {
        Usuario socio = socio();
        PagoListadoDTO pago = tarjetas.cobrar(conTarjeta(socio, plan(12000, null), 12000, "APRO", UUID.randomUUID().toString()), null);
        assertThat(pago.estado()).isEqualTo("APROBADO");
        assertThat(pago.metodoPago()).isEqualTo("TARJETA_CREDITO");
        assertThat(pago.comprobante()).startsWith("MP ");
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isEqualTo(hoy().plusDays(30));
    }

    @Test
    void unaTarjetaRechazadaNoRegistraNada() {
        Usuario socio = socio();
        assertThatThrownBy(() -> tarjetas.cobrar(conTarjeta(socio, plan(12000, null), 12000, "FUND", UUID.randomUUID().toString()), null))
                .isInstanceOf(CobroConTarjetaService.TarjetaRechazadaException.class)
                .hasMessageContaining("fondos suficientes");
        assertThat(pagosDe(socio)).isZero();
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isNull();
    }

    @Test
    void unPagoEnProcesoQuedaAVerificarYSeConfirmaSoloCuandoSeAcredita() {
        Usuario socio = socio();
        PagoListadoDTO pago = tarjetas.cobrar(conTarjeta(socio, plan(12000, null), 12000, "CONT", UUID.randomUUID().toString()), null);
        assertThat(pago.estado()).isEqualTo("PENDIENTE");
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isNull();

        tarjetas.revisarEnProceso();
        assertThat(pagoHistorialRepository.findById(pago.idPago()).orElseThrow().getEstadoPago().name()).isEqualTo("APROBADO");
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isEqualTo(hoy().plusDays(30));
    }

    @Test
    void elMismoIntentoRepetidoNoCobraDosVeces() {
        Usuario socio = socio();
        Plan plan = plan(12000, null);
        String clave = UUID.randomUUID().toString();
        PagoListadoDTO primero = tarjetas.cobrar(conTarjeta(socio, plan, 12000, "APRO", clave), null);
        PagoListadoDTO repetido = tarjetas.cobrar(conTarjeta(socio, plan, 12000, "APRO", clave), null);
        assertThat(repetido.idPago()).isEqualTo(primero.idPago());
        assertThat(pagosDe(socio)).isEqualTo(1);
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isEqualTo(hoy().plusDays(30));
    }

    @Test
    void elMismoIntentoRepetidoConMatriculaNoPareceUnCambioDePrecio() {
        reglas.actualizar(ReglasMembresia.builder()
                .matriculaMonto(BigDecimal.valueOf(5000))
                .matriculaReinscripcionDias(30)
                .congelamientoMinDias(7)
                .congelamientoMaxDiasAnio(30)
                .build());
        Usuario socio = socio();
        Plan plan = plan(12000, null);
        String clave = UUID.randomUUID().toString();
        // Socio nuevo: plan + matrícula. Después del primer cobro ya no corresponde la matrícula: el reintento (se cortó
        // la conexión) tiene que devolver ese pago, no avisar que cambió el total (recepción volvería a cobrar)
        PagoListadoDTO primero = tarjetas.cobrar(conTarjeta(socio, plan, 17000, "APRO", clave), null);
        PagoListadoDTO repetido = tarjetas.cobrar(conTarjeta(socio, plan, 17000, "APRO", clave), null);

        assertThat(repetido.idPago()).isEqualTo(primero.idPago());
        assertThat(repetido.monto()).isEqualByComparingTo("17000");
        assertThat(pagosDe(socio)).isEqualTo(1);
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isEqualTo(hoy().plusDays(30));
    }

    // Deja un cobro como queda cuando Mercado Pago lo toma y falla el registro: el intento abierto con el id del pago
    private IntentoCobroTarjeta cobradoSinRegistrar(CobroConTarjetaDTO pedido) {
        IntentoCobroTarjeta intento = intentos.abrir(pedido.idempotencia(), pedido.cobro(),
                pagos.prepararCobro(pedido.cobro()), null);
        intentos.anotarResultado(intento.getIdIntento(), pasarela.cobrar(pedido.cobro().totalMostrado(), pedido.tarjeta(),
                "SUMMIT - prueba", pedido.idempotencia()));
        return intento;
    }

    @Test
    void unCobroQueQuedoSinRegistrarSeRegistraSolo() {
        Usuario socio = socio();
        IntentoCobroTarjeta intento = cobradoSinRegistrar(conTarjeta(socio, plan(12000, null), 12000, "APRO", UUID.randomUUID().toString()));
        assertThat(pagosDe(socio)).isZero();

        // Todavía puede ser un cobro en curso: no se toca
        assertThat(tarjetas.conciliarIntentos(LocalDateTime.now().minusMinutes(2))).isZero();
        assertThat(pagosDe(socio)).isZero();

        assertThat(tarjetas.conciliarIntentos(LocalDateTime.now().plusSeconds(1))).isEqualTo(1);
        assertThat(pagosDe(socio)).isEqualTo(1);
        PagoListadoDTO pago = pagos.historialPorSocio(socio.getIdUsuario()).get(0);
        assertThat(pago.estado()).isEqualTo("APROBADO");
        assertThat(pago.monto()).isEqualByComparingTo("12000");
        assertThat(pago.comprobante()).isEqualTo("MP " + intentos.buscar(intento.getClave()).orElseThrow().getMpPaymentId());
        assertThat(intentos.buscar(intento.getClave()).orElseThrow().getEstado()).isEqualTo(EstadoIntento.REGISTRADO);
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isEqualTo(hoy().plusDays(30));

        // Otra pasada no lo registra de nuevo
        assertThat(tarjetas.conciliarIntentos(LocalDateTime.now().plusSeconds(1))).isZero();
        assertThat(pagosDe(socio)).isEqualTo(1);
    }

    @Test
    void elReintentoDeUnCobroSinRegistrarLoRegistraSinCobrarDeNuevo() {
        Usuario socio = socio();
        Plan plan = plan(12000, null);
        CobroConTarjetaDTO pedido = conTarjeta(socio, plan, 12000, "APRO", UUID.randomUUID().toString());
        IntentoCobroTarjeta intento = cobradoSinRegistrar(pedido);
        // Mientras tanto cambió el precio: el reintento registra lo que Mercado Pago ya cobró, no recalcula
        plan.setPrecioBase(BigDecimal.valueOf(15000));
        planRepository.saveAndFlush(plan);

        PagoListadoDTO pago = tarjetas.cobrar(pedido, null);

        assertThat(pago.monto()).isEqualByComparingTo("12000");
        assertThat(pago.comprobante()).isEqualTo("MP " + intentos.buscar(intento.getClave()).orElseThrow().getMpPaymentId());
        assertThat(pagosDe(socio)).isEqualTo(1);
        assertThat(intentos.buscar(intento.getClave()).orElseThrow().getEstado()).isEqualTo(EstadoIntento.REGISTRADO);
    }

    @Test
    void unaTarjetaRechazadaCierraElIntento() {
        Usuario socio = socio();
        String clave = UUID.randomUUID().toString();
        assertThatThrownBy(() -> tarjetas.cobrar(conTarjeta(socio, plan(12000, null), 12000, "FUND", clave), null))
                .isInstanceOf(CobroConTarjetaService.TarjetaRechazadaException.class);
        assertThat(intentos.buscar(clave).orElseThrow().getEstado()).isEqualTo(EstadoIntento.RECHAZADO);
        assertThat(tarjetas.conciliarIntentos(LocalDateTime.now().plusSeconds(1))).isZero();
    }

    @Test
    void conUnCobroDeHaceInstantesNoSeLlegaACobrarLaTarjeta() {
        Usuario socio = socio();
        Plan plan = plan(12000, null);
        pagos.registrarPago(cobro(socio, plan, 12000), "otro-puesto", null);
        String clave = UUID.randomUUID().toString();

        assertThatThrownBy(() -> tarjetas.cobrar(conTarjeta(socio, plan, 12000, "APRO", clave), null))
                .isInstanceOf(PagoService.CobroRepetidoException.class);
        assertThat(intentos.buscar(clave)).isEmpty();
        assertThat(pagosDe(socio)).isEqualTo(1);
    }

    @Test
    void siCambioElTotalNoSeLlegaACobrar() {
        Usuario socio = socio();
        assertThatThrownBy(() -> tarjetas.cobrar(conTarjeta(socio, plan(12000, null), 10000, "APRO", UUID.randomUUID().toString()), null))
                .isInstanceOf(PagoService.TotalCambiadoException.class);
        assertThat(pagosDe(socio)).isZero();
    }
}
