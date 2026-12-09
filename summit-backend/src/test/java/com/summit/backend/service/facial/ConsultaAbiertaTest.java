package com.summit.backend.service.facial;

import com.summit.backend.service.AvisosIngreso;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La consulta del panel que queda abierta (long polling): contesta en el momento en que pasa algo, y si no pasa nada,
 * al vencer la espera. Sin Spring: las dos clases guardan todo en memoria.
 */
class ConsultaAbiertaTest {

    private static long ms(long desdeNanos) {
        return (System.nanoTime() - desdeNanos) / 1_000_000;
    }

    @Test
    void laFichaSaleApenasLaCamaraReconoceAAlguien() throws Exception {
        EventosFaciales eventos = new EventosFaciales();
        long desde = eventos.desde(-1).seq();
        long inicio = System.nanoTime();
        CompletableFuture<EventosFaciales.Novedades> consulta = CompletableFuture.supplyAsync(() -> {
            try {
                return eventos.esperar(desde, Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(300);
        assertThat(consulta).isNotDone(); // sin novedades, sigue esperando
        eventos.publicar(EventosFaciales.INGRESO, Map.of("nombreSocio", "Socio de prueba"));
        EventosFaciales.Novedades novedades = consulta.get(2, TimeUnit.SECONDS);
        assertThat(novedades.eventos()).hasSize(1);
        assertThat(ms(inicio)).isLessThan(2_000); // contestó con el evento, no a los 10 s
    }

    @Test
    void tambienContestaCuandoCambiaElBotonDeLaCamara() throws Exception {
        EventosFaciales eventos = new EventosFaciales();
        long desde = eventos.desde(-1).seq();
        CompletableFuture<EventosFaciales.Novedades> consulta = CompletableFuture.supplyAsync(() -> {
            try {
                return eventos.esperar(desde, Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(200);
        eventos.encender(false); // recepción apagó la cámara
        assertThat(consulta.get(2, TimeUnit.SECONDS).camara().encendida()).isFalse();
    }

    @Test
    void sinNovedadesContestaAlVencerLaEspera() throws Exception {
        EventosFaciales eventos = new EventosFaciales();
        long desde = eventos.desde(-1).seq();
        long inicio = System.nanoTime();
        assertThat(eventos.esperar(desde, Duration.ofMillis(400)).eventos()).isEmpty();
        assertThat(ms(inicio)).isBetween(350L, 1_500L);
    }

    @Test
    void laPrimeraConsultaYLaDeOtraSesionContestanYa() throws Exception {
        EventosFaciales eventos = new EventosFaciales();
        long inicio = System.nanoTime();
        eventos.esperar(-1, Duration.ofSeconds(10)); // recién abierta la pantalla
        eventos.esperar(57, Duration.ofSeconds(10)); // un número de antes de reiniciar el backend
        assertThat(ms(inicio)).isLessThan(500);
    }

    @Test
    void elAvisoDeLaBarraSaleApenasSeRegistraUnIngreso() throws Exception {
        AvisosIngreso avisos = new AvisosIngreso();
        long desde = avisos.desde(0).seq();
        long inicio = System.nanoTime();
        CompletableFuture<AvisosIngreso.Novedades> consulta = CompletableFuture.supplyAsync(() -> {
            try {
                return avisos.esperar(desde, Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(300);
        assertThat(consulta).isNotDone();
        avisos.dniDesconocido("12345678");
        assertThat(consulta.get(2, TimeUnit.SECONDS).avisos()).hasSize(1);
        assertThat(ms(inicio)).isLessThan(2_000);

        long siguiente = avisos.desde(0).seq();
        long otro = System.nanoTime();
        assertThat(avisos.esperar(siguiente, Duration.ofMillis(300)).avisos()).isEmpty();
        assertThat(ms(otro)).isBetween(250L, 1_500L);
    }
}
