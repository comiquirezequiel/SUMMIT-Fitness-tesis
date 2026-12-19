package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.CobroRequestDTO;
import com.summit.backend.dto.DescuentoDTO;
import com.summit.backend.dto.DescuentoRequestDTO;
import com.summit.backend.dto.PagoListadoDTO;
import com.summit.backend.dto.PresupuestoDTO;
import com.summit.backend.dto.SocioResponseDTO;
import com.summit.backend.model.EstadoPago;
import com.summit.backend.model.MetodoPago;
import com.summit.backend.model.PagoHistorial;
import com.summit.backend.model.Plan;
import com.summit.backend.model.ReglasMembresia;
import com.summit.backend.model.Rol;
import com.summit.backend.model.TipoDescuento;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.PagoHistorialRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cobros (PagoService): solo un pago aprobado extiende la membresía, el total lo calcula el backend (plan - descuento
 * + matrícula) y no se cobra si el total que vio recepción ya no es el que corresponde.
 */
class CobrosTest extends PruebaIntegracion {

    @Autowired PagoService pagos;
    @Autowired DescuentoService descuentos;
    @Autowired ReglasMembresiaService reglas;
    @Autowired PagoHistorialRepository pagoHistorialRepository;
    @Autowired SocioService socios;

    private LocalDate vencimiento(Usuario socio) {
        return suscripcionRepository.ultimoVencimiento(socio.getIdUsuario());
    }

    private SocioResponseDTO enLaLista(Usuario socio) {
        return socios.listarTodos().stream()
                .filter(s -> s.idSocio().equals(socio.getIdUsuario()))
                .findFirst()
                .orElseThrow();
    }

    private void matricula(int monto, int diasReinscripcion) {
        reglas.actualizar(ReglasMembresia.builder()
                .matriculaMonto(BigDecimal.valueOf(monto))
                .matriculaReinscripcionDias(diasReinscripcion)
                .congelamientoMinDias(7)
                .congelamientoMaxDiasAnio(30)
                .build());
    }

    @Test
    void unCobroAprobadoExtiendeLaMembresiaDesdeElVencimientoActual() {
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        PagoListadoDTO primero = pagos.registrarPago(cobro(socio, plan, 10000), null);
        assertThat(primero.estado()).isEqualTo("APROBADO");
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(30));
        assertThat(primero.venceMembresia()).isEqualTo(hoy().plusDays(30));

        pagos.registrarPago(cobro(socio, plan, 10000), null);
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(60));
    }

    @Test
    void unCobroAVerificarNoExtiendeHastaQueElAdminLoAprueba() {
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        CobroRequestDTO pedido = cobro(socio, plan, 10000).toBuilder().metodoPago("TRANSFERENCIA").aVerificar(true).build();
        PagoListadoDTO pago = pagos.registrarPago(pedido, null);
        assertThat(pago.estado()).isEqualTo("PENDIENTE");
        assertThat(vencimiento(socio)).isNull();

        PagoListadoDTO aprobado = pagos.verificarPago(pago.idPago(), true, null);
        assertThat(aprobado.estado()).isEqualTo("APROBADO");
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(30));
        assertThatThrownBy(() -> pagos.verificarPago(pago.idPago(), true, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unCobroRechazadoNoExtiende() {
        Usuario socio = socio();
        CobroRequestDTO pedido = cobro(socio, plan(10000, null), 10000).toBuilder().metodoPago("MERCADO_PAGO").aVerificar(true).build();
        PagoListadoDTO pago = pagos.registrarPago(pedido, null);
        assertThat(pagos.verificarPago(pago.idPago(), false, null).estado()).isEqualTo("RECHAZADO");
        assertThat(vencimiento(socio)).isNull();
    }

    @Test
    void elEfectivoNoPuedeQuedarAVerificar() {
        CobroRequestDTO pedido = cobro(socio(), plan(10000, null), 10000).toBuilder().aVerificar(true).build();
        assertThatThrownBy(() -> pagos.registrarPago(pedido, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void elTotalEsElPlanMenosElDescuentoMasLaMatricula() {
        matricula(5000, 30);
        DescuentoDTO familiar = descuentos.crear(new DescuentoRequestDTO("Familiar prueba", TipoDescuento.PORCENTAJE, BigDecimal.TEN, true));
        Usuario socio = socio();
        CobroRequestDTO pedido = cobro(socio, plan(10000, null), 14000).toBuilder().idDescuento(familiar.idDescuento()).build();

        PresupuestoDTO presupuesto = pagos.presupuesto(pedido);
        assertThat(presupuesto.descuentoMonto()).isEqualByComparingTo("1000");
        assertThat(presupuesto.matriculaCorresponde()).isTrue();
        assertThat(presupuesto.total()).isEqualByComparingTo("14000");

        PagoListadoDTO pago = pagos.registrarPago(pedido, null);
        assertThat(pago.monto()).isEqualByComparingTo("14000");
        assertThat(pago.precioLista()).isEqualByComparingTo("10000");
        assertThat(pago.matriculaMonto()).isEqualByComparingTo("5000");
        assertThat(pago.descuentoNombre()).isEqualTo("Familiar prueba");
        // Ya tiene membresía: el próximo cobro no lleva matrícula
        assertThat(pagos.presupuesto(cobro(socio, plan(10000, null), 10000)).matriculaCorresponde()).isFalse();
    }

    @Test
    void laMatriculaSePuedeBonificar() {
        matricula(5000, 30);
        CobroRequestDTO pedido = cobro(socio(), plan(10000, null), 10000).toBuilder().bonificarMatricula(true).build();
        PagoListadoDTO pago = pagos.registrarPago(pedido, null);
        assertThat(pago.monto()).isEqualByComparingTo("10000");
        assertThat(pago.matriculaMonto()).isEqualByComparingTo("0");
    }

    @Test
    void siElTotalCambioNoSeCobraNada() {
        Usuario socio = socio();
        assertThatThrownBy(() -> pagos.registrarPago(cobro(socio, plan(10000, null), 9000), null))
                .isInstanceOf(PagoService.TotalCambiadoException.class)
                .hasMessageContaining("10.000");
        assertThat(pagoHistorialRepository.findByUsuarioIdUsuarioOrderByFechaPagoDesc(socio.getIdUsuario())).isEmpty();
    }

    @Test
    void sinElTotalQueVioRecepcionNoSeCobra() {
        CobroRequestDTO pedido = cobro(socio(), plan(10000, null), 10000).toBuilder().totalMostrado(null).build();
        assertThatThrownBy(() -> pagos.registrarPago(pedido, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void laMatriculaVuelveACobrarseDespuesDeMuchoTiempoSinCuota() {
        matricula(5000, 30);
        Plan plan = plan(10000, null);
        Usuario volvio = socio();
        membresia(volvio, plan, hoy().minusDays(45));
        PresupuestoDTO conMatricula = pagos.presupuesto(cobro(volvio, plan, 15000));
        assertThat(conMatricula.matriculaCorresponde()).isTrue();
        assertThat(conMatricula.matriculaMotivo()).contains("Reinscripción");

        Usuario reciente = socio();
        membresia(reciente, plan, hoy().minusDays(20));
        assertThat(pagos.presupuesto(cobro(reciente, plan, 10000)).matriculaCorresponde()).isFalse();
    }

    @Test
    void laListaDeSociosMarcaElCobroAVerificarHastaQueSeConfirma() {
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        CobroRequestDTO pedido = cobro(socio, plan, 10000).toBuilder().metodoPago("TRANSFERENCIA").aVerificar(true).build();
        PagoListadoDTO pago = pagos.registrarPago(pedido, null);
        assertThat(enLaLista(socio).cobroAVerificar()).isTrue();
        assertThat(socios.buscarPorId(socio.getIdUsuario()).cobroAVerificar()).isTrue();

        pagos.verificarPago(pago.idPago(), true, null);
        SocioResponseDTO alDia = enLaLista(socio);
        assertThat(alDia.cobroAVerificar()).isFalse();
        assertThat(alDia.idPlanActual()).isEqualTo(plan.getIdPlan());
        assertThat(socios.buscarPorId(socio.getIdUsuario()).cobroAVerificar()).isFalse();
    }

    @Test
    void unCobroAVerificarOlvidadoNoFrenaElCobro() {
        Usuario socio = socio();
        pagoHistorialRepository.save(PagoHistorial.builder()
                .usuario(socio)
                .plan(plan(10000, null))
                .montoAbonado(BigDecimal.valueOf(10000))
                .metodoPago(MetodoPago.TRANSFERENCIA)
                .estadoPago(EstadoPago.PENDIENTE)
                .fechaPago(LocalDateTime.now().minusDays(PagoService.DIAS_COBRO_A_VERIFICAR + 1))
                .build());
        assertThat(enLaLista(socio).cobroAVerificar()).isFalse();
        assertThat(socios.buscarPorId(socio.getIdUsuario()).cobroAVerificar()).isFalse();
    }

    @Test
    void elMismoIntentoRepetidoDevuelveElCobroYaRegistrado() {
        matricula(5000, 30);
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        // Con matrícula: después del primer cobro el total ya sería otro (10000), pero el reintento no se recalcula
        CobroRequestDTO pedido = cobro(socio, plan, 15000);
        PagoListadoDTO primero = pagos.registrarPago(pedido, "intento-1", null);
        PagoListadoDTO repetido = pagos.registrarPago(pedido, "intento-1", null);

        assertThat(repetido.idPago()).isEqualTo(primero.idPago());
        assertThat(pagos.historialPorSocio(socio.getIdUsuario())).hasSize(1);
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(30));
    }

    @Test
    void otroIntentoEsOtroCobro() {
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        pagos.registrarPago(cobro(socio, plan, 10000), "intento-1", null);

        // Otro puesto le cobra lo mismo enseguida: no se registra hasta que recepción confirme que es otro cobro
        assertThatThrownBy(() -> pagos.registrarPago(cobro(socio, plan, 10000), "intento-2", null))
                .isInstanceOf(PagoService.CobroRepetidoException.class)
                .hasMessageContaining("hace instantes");
        assertThat(pagos.historialPorSocio(socio.getIdUsuario())).hasSize(1);
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(30));

        pagos.registrarPago(cobro(socio, plan, 10000).toBuilder().confirmarRepetido(true).build(), "intento-2", null);
        assertThat(pagos.historialPorSocio(socio.getIdUsuario())).hasSize(2);
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(60));
    }

    @Test
    void unCobroViejoORechazadoNoPideConfirmacion() {
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        CobroRequestDTO transferencia = cobro(socio, plan, 10000).toBuilder().metodoPago("TRANSFERENCIA").aVerificar(true).build();
        PagoListadoDTO rechazado = pagos.verificarPago(pagos.registrarPago(transferencia, "intento-1", null).idPago(), false, null);
        assertThat(rechazado.estado()).isEqualTo("RECHAZADO");
        PagoListadoDTO viejo = pagos.registrarPago(cobro(socio, plan, 10000), "intento-2", null);
        PagoHistorial guardado = pagoHistorialRepository.findById(viejo.idPago()).orElseThrow();
        guardado.setFechaPago(LocalDateTime.now().minusMinutes(PagoService.MINUTOS_COBRO_REPETIDO + 1));
        pagoHistorialRepository.saveAndFlush(guardado);

        pagos.registrarPago(cobro(socio, plan, 10000), "intento-3", null);
        assertThat(pagos.historialPorSocio(socio.getIdUsuario())).hasSize(3);
    }

    @Test
    void laClaveDeUnIntentoNoSirveParaOtroSocio() {
        Plan plan = plan(10000, null);
        pagos.registrarPago(cobro(socio(), plan, 10000), "intento-1", null);
        Usuario otro = socio();

        assertThatThrownBy(() -> pagos.registrarPago(cobro(otro, plan, 10000), "intento-1", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(pagos.historialPorSocio(otro.getIdUsuario())).isEmpty();
    }

    @Test
    void unDebitoAutomaticoNoSeCargaAMano() {
        CobroRequestDTO pedido = cobro(socio(), plan(10000, null), 10000).toBuilder().metodoPago("DEBITO_AUTOMATICO").build();
        assertThatThrownBy(() -> pagos.registrarPago(pedido, null)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- Alta con débito automático: Mercado Pago cobra el primer mes y la matrícula se cobra aparte ----

    @Test
    void laMatriculaSeCobraAparteSinExtenderLaMembresiaYNoVuelveACorresponder() {
        matricula(5000, 30);
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        PagoService.MatriculaDTO antes = pagos.consultarMatricula(socio.getIdUsuario());
        assertThat(antes.corresponde()).isTrue();
        assertThat(antes.monto()).isEqualByComparingTo("5000");

        PagoListadoDTO pago = pagos.registrarMatricula(cobro(socio, plan, 5000), "matricula-" + System.nanoTime(), null);
        assertThat(pago.soloMatricula()).isTrue();
        assertThat(pago.plan()).isEqualTo("Matrícula");
        assertThat(pago.monto()).isEqualByComparingTo("5000");
        assertThat(pago.matriculaMonto()).isEqualByComparingTo("5000");
        assertThat(pago.estado()).isEqualTo("APROBADO");
        // No extiende la membresía: la extiende el primer débito
        assertThat(pago.venceMembresia()).isNull();
        assertThat(vencimiento(socio)).isNull();
        // Ya pagó la matrícula: ni la consulta ni el cobro común se la vuelven a pedir
        assertThat(pagos.consultarMatricula(socio.getIdUsuario()).corresponde()).isFalse();
        assertThat(pagos.presupuesto(cobro(socio, plan, 10000)).matriculaCorresponde()).isFalse();

        // Entra el primer cobro de Mercado Pago: extiende la membresía, y la matrícula sigue sin corresponder
        pagos.registrarCobroAutomatico(socio, plan, BigDecimal.valueOf(10000), "mp-" + System.nanoTime(), LocalDateTime.now());
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(30));
        assertThat(pagos.consultarMatricula(socio.getIdUsuario()).corresponde()).isFalse();
    }

    @Test
    void laMatriculaAparteNoSeCobraDosVeces() {
        matricula(5000, 30);
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        String clave = "matricula-" + System.nanoTime();
        PagoListadoDTO primero = pagos.registrarMatricula(cobro(socio, plan, 5000), clave, null);
        // El mismo intento repetido (se cortó la conexión): devuelve el mismo cobro
        assertThat(pagos.registrarMatricula(cobro(socio, plan, 5000), clave, null).idPago()).isEqualTo(primero.idPago());
        // Otro intento: ya no corresponde
        assertThatThrownBy(() -> pagos.registrarMatricula(cobro(socio, plan, 5000), "otra-" + System.nanoTime(), null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(pagos.historialPorSocio(socio.getIdUsuario())).hasSize(1);
    }

    @Test
    void siLaMatriculaCambioOFueVerificableNoSeCobra() {
        matricula(5000, 30);
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        assertThatThrownBy(() -> pagos.registrarMatricula(cobro(socio, plan, 4000), "m-" + System.nanoTime(), null))
                .isInstanceOf(PagoService.TotalCambiadoException.class);
        CobroRequestDTO aVerificar = cobro(socio, plan, 5000).toBuilder().metodoPago("TRANSFERENCIA").aVerificar(true).build();
        assertThatThrownBy(() -> pagos.registrarMatricula(aVerificar, "m-" + System.nanoTime(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(pagos.historialPorSocio(socio.getIdUsuario())).isEmpty();
    }

    @Test
    void sinMatriculaQueCobrarNoSeRegistraNada() {
        matricula(0, 30);
        Usuario socio = socio();
        assertThat(pagos.consultarMatricula(socio.getIdUsuario()).corresponde()).isFalse();
        assertThatThrownBy(() -> pagos.registrarMatricula(cobro(socio, plan(10000, null), 0), "m-" + System.nanoTime(), null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anularLaMatriculaAparteNoTocaLaMembresia() {
        matricula(5000, 30);
        Usuario socio = socio();
        Plan plan = plan(10000, null);
        PagoListadoDTO matricula = pagos.registrarMatricula(cobro(socio, plan, 5000), "m-" + System.nanoTime(), null);
        pagos.registrarCobroAutomatico(socio, plan, BigDecimal.valueOf(10000), "mp-" + System.nanoTime(), LocalDateTime.now());
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(30));

        PagoListadoDTO anulado = pagos.anularPago(matricula.idPago(), "Se cobró por error", usuario(Rol.ADMIN).getEmail());
        assertThat(anulado.anulado()).isTrue();
        assertThat(vencimiento(socio)).isEqualTo(hoy().plusDays(30));
    }
}
