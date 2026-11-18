package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.CobroRequestDTO;
import com.summit.backend.model.Plan;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.PagoHistorialRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cobros que llegan al mismo tiempo desde varios hilos (el mismo pedido repetido, o dos puestos de recepción). Estos
 * tests no corren dentro de una transacción (cada hilo necesita ver lo que confirmó el otro): borran lo que crean. Los
 * cobros son de un plan sin precio, que no se factura ni mueve la caja.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CobrosConcurrentesTest extends PruebaIntegracion {

    private static final int HILOS = 8;

    @Autowired PagoService pagos;
    @Autowired PagoHistorialRepository pagoHistorialRepository;

    private Usuario socio;
    private Plan plan;

    @AfterEach
    void borrar() {
        if (socio != null) {
            pagoHistorialRepository.deleteAll(pagoHistorialRepository.findByUsuarioIdUsuarioOrderByFechaPagoDesc(socio.getIdUsuario()));
            suscripcionRepository.deleteAll(suscripcionRepository.findByUsuarioIdUsuario(socio.getIdUsuario()));
            usuarioRepository.delete(socio);
        }
        if (plan != null) {
            planRepository.delete(plan);
        }
    }

    // Lanza todos los cobros a la vez. Devuelve los ids de los pagos que respondieron y las excepciones de los demás
    private List<Object> aLaVez(IntFunction<Callable<Long>> cobro) throws InterruptedException {
        ExecutorService hilos = Executors.newFixedThreadPool(HILOS);
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Long>> pedidos = new ArrayList<>();
        for (int i = 0; i < HILOS; i++) {
            Callable<Long> tarea = cobro.apply(i);
            pedidos.add(hilos.submit(() -> {
                largada.await();
                return tarea.call();
            }));
        }
        largada.countDown();
        List<Object> resultados = new ArrayList<>();
        for (Future<Long> pedido : pedidos) {
            try {
                resultados.add(pedido.get());
            } catch (ExecutionException e) {
                resultados.add(e.getCause());
            }
        }
        hilos.shutdown();
        assertThat(hilos.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        return resultados;
    }

    private long pagosDelSocio() {
        return pagoHistorialRepository.findByUsuarioIdUsuarioOrderByFechaPagoDesc(socio.getIdUsuario()).size();
    }

    @Test
    void elMismoPedidoAlMismoTiempoRegistraUnSoloCobro() throws InterruptedException {
        socio = socio();
        plan = plan(0, null);
        CobroRequestDTO pedido = cobro(socio, plan, 0);

        List<Object> resultados = aLaVez(i -> () -> pagos.registrarPago(pedido, "misma-clave-" + socio.getIdUsuario(), null).idPago());

        Set<Object> distintos = new HashSet<>(resultados);
        assertThat(distintos).hasSize(1);
        assertThat(distintos.iterator().next()).isInstanceOf(Long.class);
        assertThat(pagosDelSocio()).isEqualTo(1);
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isEqualTo(hoy().plusDays(30));
    }

    @Test
    void variosPuestosAlMismoTiempoRegistranUnSoloCobroYLosDemasTienenQueConfirmar() throws InterruptedException {
        socio = socio();
        plan = plan(0, null);
        CobroRequestDTO pedido = cobro(socio, plan, 0);

        List<Object> resultados = aLaVez(i -> () -> pagos.registrarPago(pedido, "puesto-" + i + "-" + socio.getIdUsuario(), null).idPago());

        assertThat(resultados.stream().filter(Long.class::isInstance)).hasSize(1);
        assertThat(resultados.stream().filter(PagoService.CobroRepetidoException.class::isInstance)).hasSize(HILOS - 1);
        assertThat(pagosDelSocio()).isEqualTo(1);
        assertThat(suscripcionRepository.ultimoVencimiento(socio.getIdUsuario())).isEqualTo(hoy().plusDays(30));
    }
}
