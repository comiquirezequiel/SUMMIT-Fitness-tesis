package com.summit.backend.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bloqueo de contraseñas equivocadas, en dos niveles (queda en memoria: reiniciar el backend lo borra, y alcanza):
 * <ul>
 *   <li>Por cuenta y lugar: 5 fallos seguidos con un email desde una misma PC (IP) hacen esperar 15 minutos a esa
 *       cuenta <em>en esa PC</em>. Así alguien de la red no puede dejar afuera al administrador probando 5 contraseñas
 *       desde su celular: el admin sigue entrando desde recepción.</li>
 *   <li>Por cuenta, desde cualquier lugar: 20 fallos con un mismo email, vengan de donde vengan, la bloquean 15 minutos
 *       en todas las PC (alguien que prueba contraseñas cambiando de IP).</li>
 * </ul>
 * Vale también para emails que no existen, así el bloqueo no revela cuáles están registrados. Cada bloqueo queda en
 * el registro del backend (con el email enmascarado) para que el administrador vea si alguien está probando.
 */
@Component
@Slf4j
public class IntentosDeLogin {

    static final int MAXIMO = 5;
    static final int MAXIMO_DESDE_CUALQUIER_LUGAR = 20;
    static final Duration ESPERA = Duration.ofMinutes(15);
    // Para que nadie llene la memoria probando emails al azar
    private static final int CUENTAS_MAXIMAS = 10_000;

    private record Estado(int fallos, Instant ultimo) {
    }

    private final ConcurrentHashMap<String, Estado> porCuentaYLugar = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Estado> porCuenta = new ConcurrentHashMap<>();

    private static String cuenta(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static String par(String email, String ip) {
        return cuenta(email) + "|" + (ip == null ? "" : ip);
    }

    /** Minutos que le faltan esperar a la cuenta desde esa IP; 0 si puede intentar. */
    public long minutosDeEspera(String email, String ip) {
        return Math.max(espera(porCuentaYLugar, par(email, ip), MAXIMO),
                espera(porCuenta, cuenta(email), MAXIMO_DESDE_CUALQUIER_LUGAR));
    }

    /** Como {@link #minutosDeEspera(String, String)}, sin IP (un único lugar). */
    public long minutosDeEspera(String email) {
        return minutosDeEspera(email, "");
    }

    public void anotarFallo(String email, String ip) {
        int enEsteLugar = sumar(porCuentaYLugar, par(email, ip));
        int total = sumar(porCuenta, cuenta(email));
        if (enEsteLugar == MAXIMO) {
            log.warn("Login bloqueado 15 minutos para {} desde {}: {} contraseñas equivocadas seguidas",
                    enmascarar(email), ip, MAXIMO);
        }
        if (total == MAXIMO_DESDE_CUALQUIER_LUGAR) {
            log.warn("Login bloqueado 15 minutos para {} desde cualquier PC: {} contraseñas equivocadas desde distintos lugares",
                    enmascarar(email), MAXIMO_DESDE_CUALQUIER_LUGAR);
        }
    }

    public void anotarFallo(String email) {
        anotarFallo(email, "");
    }

    /** Entró bien: quien sabe la contraseña deja la cuenta en cero (en ese lugar y en total). */
    public void anotarExito(String email, String ip) {
        porCuentaYLugar.remove(par(email, ip));
        porCuenta.remove(cuenta(email));
    }

    public void anotarExito(String email) {
        anotarExito(email, "");
    }

    @Scheduled(fixedRate = 600_000)
    public void limpiar() {
        Instant limite = Instant.now().minus(ESPERA);
        porCuentaYLugar.entrySet().removeIf(e -> e.getValue().ultimo().isBefore(limite));
        porCuenta.entrySet().removeIf(e -> e.getValue().ultimo().isBefore(limite));
    }

    private long espera(Map<String, Estado> mapa, String clave, int maximo) {
        Estado estado = mapa.get(clave);
        if (estado == null || estado.fallos() < maximo) {
            return 0;
        }
        Duration falta = ESPERA.minus(Duration.between(estado.ultimo(), Instant.now()));
        if (falta.isNegative() || falta.isZero()) {
            mapa.remove(clave);
            return 0;
        }
        return Math.max(1, falta.toMinutes() + (falta.toSecondsPart() > 0 ? 1 : 0));
    }

    // Devuelve cuántos fallos lleva esa clave (0 si el mapa está lleno y no se pudo anotar)
    private int sumar(ConcurrentHashMap<String, Estado> mapa, String clave) {
        if (mapa.size() >= CUENTAS_MAXIMAS && !mapa.containsKey(clave)) {
            limpiar();
            if (mapa.size() >= CUENTAS_MAXIMAS) {
                return 0;
            }
        }
        return mapa.merge(clave, new Estado(1, Instant.now()),
                (anterior, nuevo) -> new Estado(anterior.fallos() + 1, nuevo.ultimo())).fallos();
    }

    // "ad***@summit.com": alcanza para reconocer la cuenta sin dejar el email entero en el registro
    static String enmascarar(String email) {
        String limpio = cuenta(email);
        int arroba = limpio.indexOf('@');
        if (arroba < 0) {
            return limpio.length() <= 2 ? "***" : limpio.substring(0, 2) + "***";
        }
        return limpio.substring(0, Math.min(2, arroba)) + "***" + limpio.substring(arroba);
    }
}
