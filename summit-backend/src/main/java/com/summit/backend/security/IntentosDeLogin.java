package com.summit.backend.security;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bloqueo por cuenta: después de 5 contraseñas equivocadas seguidas, esa cuenta espera 15 minutos, venga de la IP que
 * venga (el límite por IP de RateLimitingFilter solo frena a quien prueba desde un mismo lugar). Vale también para
 * emails que no existen, así el bloqueo no revela cuáles están registrados. Queda en memoria: reiniciar el backend lo
 * borra, y alcanza con eso.
 */
@Component
public class IntentosDeLogin {

    static final int MAXIMO = 5;
    static final Duration ESPERA = Duration.ofMinutes(15);
    // Para que nadie llene la memoria probando emails al azar
    private static final int CUENTAS_MAXIMAS = 10_000;

    private record Estado(int fallos, Instant ultimo) {
    }

    private final ConcurrentHashMap<String, Estado> porCuenta = new ConcurrentHashMap<>();

    private static String clave(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    /** Minutos que le faltan esperar a la cuenta; 0 si puede intentar. */
    public long minutosDeEspera(String email) {
        Estado estado = porCuenta.get(clave(email));
        if (estado == null || estado.fallos() < MAXIMO) {
            return 0;
        }
        Duration falta = ESPERA.minus(Duration.between(estado.ultimo(), Instant.now()));
        if (falta.isNegative() || falta.isZero()) {
            porCuenta.remove(clave(email));
            return 0;
        }
        return Math.max(1, falta.toMinutes() + (falta.toSecondsPart() > 0 ? 1 : 0));
    }

    public void anotarFallo(String email) {
        if (porCuenta.size() >= CUENTAS_MAXIMAS && !porCuenta.containsKey(clave(email))) {
            limpiar();
            if (porCuenta.size() >= CUENTAS_MAXIMAS) {
                return;
            }
        }
        porCuenta.merge(clave(email), new Estado(1, Instant.now()),
                (anterior, nuevo) -> new Estado(anterior.fallos() + 1, nuevo.ultimo()));
    }

    public void anotarExito(String email) {
        porCuenta.remove(clave(email));
    }

    @Scheduled(fixedRate = 600_000)
    public void limpiar() {
        Instant limite = Instant.now().minus(ESPERA);
        porCuenta.entrySet().removeIf(e -> e.getValue().ultimo().isBefore(limite));
    }
}
