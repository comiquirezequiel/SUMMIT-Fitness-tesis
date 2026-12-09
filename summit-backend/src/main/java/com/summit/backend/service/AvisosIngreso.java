package com.summit.backend.service;

import com.summit.backend.dto.CheckInResponse;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/**
 * El aviso de la barra de arriba del panel: cada ingreso que se registra en recepción (por DNI o por la cámara), con un
 * resumen de quién es y si pudo pasar. Así recepción se entera aunque esté en otra pantalla (cobrando, en la caja...).
 * El panel deja una consulta abierta (GET /api/asistencia/avisos?desde=N&espera=25, ver {@link #esperar}) que contesta
 * apenas se registra o se anula un ingreso.
 *
 * <p>En memoria, como EventosFaciales: lo que queda registrado es el ingreso en logs_asistencia. Si el backend se
 * reinicia, cambia la "sesión" y el panel vuelve a empezar a contar.</p>
 */
@Component
public class AvisosIngreso {

    public static final String SOCIO = "SOCIO";
    public static final String PERSONAL = "PERSONAL";
    public static final String DESCONOCIDO = "DESCONOCIDO";

    private static final int GUARDADOS = 30;
    // Al abrir el panel se muestran los últimos de hoy como historial (sin saltar como avisos nuevos)
    private static final int HISTORIAL = 10;

    /**
     * nombre: el de la persona (o "DNI 30123456" / "Persona sin reconocer"). detalle: el resumen en una línea (lo que le
     * queda de cuota, la falta que no lo deja pasar, entrada o salida del personal). metodo: DNI o FACIAL.
     */
    public record Aviso(long seq, Instant fecha, String hora, String tipo, Long idLog, Long idUsuario, String nombre,
                        String dni, boolean permitido, String metodo, String detalle, Long fotoVersion) {}

    /**
     * avisos: con desde negativo, el historial (los últimos de hoy); si no, los nuevos, del más viejo al más nuevo.
     * ahora: la hora del backend, para que el panel sepa cuánto hace de cada uno (uno viejo, por ejemplo de cuando la
     * pestaña estuvo oculta, va al historial sin saltar como aviso).
     */
    public record Novedades(String sesion, long seq, Instant ahora, List<Aviso> avisos, List<Long> anulados) {}

    // Un ingreso anulado por recepción: su aviso sale del historial y el panel lo saca también (idLog)
    private record Anulacion(long seq, Long idLog) {}

    private final String sesion = UUID.randomUUID().toString();
    private final Deque<Aviso> ultimos = new ArrayDeque<>();
    private final Deque<Anulacion> anulaciones = new ArrayDeque<>();
    private long seq;

    /** Una ficha de recepción: la de un socio (permitido o no) o el paso de alguien del personal. */
    public void publicar(CheckInResponse ficha) {
        if (ficha == null) {
            return;
        }
        boolean personal = ficha.getFichada() != null;
        agregar(personal ? PERSONAL : SOCIO, ficha.getIdLog(), ficha.getIdUsuario(), ficha.getNombreSocio(),
                ficha.getDni(), ficha.isPermitido(), ficha.getMetodo() == null ? "DNI" : ficha.getMetodo(),
                personal ? detallePersonal(ficha) : detalleSocio(ficha), ficha.getFotoVersion());
    }

    /** Se cargó un DNI que no es de nadie. */
    public void dniDesconocido(String dni) {
        String limpio = dni == null ? "" : dni.trim();
        if (limpio.length() > 20) {
            limpio = limpio.substring(0, 20);
        }
        agregar(DESCONOCIDO, null, null, limpio.isEmpty() ? "DNI sin cargar" : "DNI " + limpio, limpio, false, "DNI",
                "No es socio: no hay nadie con ese DNI", null);
    }

    /** Recepción anuló ese ingreso: no fue un ingreso, así que su aviso desaparece (también del panel abierto). */
    public synchronized void anulado(Long idLog) {
        if (idLog == null) {
            return;
        }
        ultimos.removeIf(a -> idLog.equals(a.idLog()));
        anulaciones.addLast(new Anulacion(++seq, idLog));
        while (anulaciones.size() > GUARDADOS) {
            anulaciones.removeFirst();
        }
        notifyAll();
    }

    /** anulados: los idLog anulados después de {@code desde}, para que el panel los saque (con desde negativo, ninguno). */
    public synchronized Novedades desde(long desde) {
        if (desde < 0) {
            LocalDate hoy = LocalDate.now();
            List<Aviso> deHoy = ultimos.stream()
                    .filter(a -> a.fecha().atZone(ZoneId.systemDefault()).toLocalDate().equals(hoy)).toList();
            return new Novedades(sesion, seq, Instant.now(),
                    deHoy.subList(Math.max(0, deHoy.size() - HISTORIAL), deHoy.size()), List.of());
        }
        return new Novedades(sesion, seq, Instant.now(), ultimos.stream().filter(a -> a.seq() > desde).toList(),
                anulaciones.stream().filter(a -> a.seq() > desde).map(Anulacion::idLog).toList());
    }

    /**
     * Como {@link #desde}, pero si no hay nada nuevo deja la consulta abierta hasta {@code espera} y contesta en el
     * momento en que se registra o se anula un ingreso (long polling). Con desde negativo, o de otra sesión, contesta ya.
     */
    public synchronized Novedades esperar(long desde, Duration espera) throws InterruptedException {
        long limite = System.nanoTime() + espera.toNanos();
        while (desde >= 0 && desde == seq) {
            long restanMs = (limite - System.nanoTime()) / 1_000_000;
            if (restanMs <= 0) {
                break;
            }
            wait(restanMs);
        }
        return desde(desde);
    }

    private synchronized void agregar(String tipo, Long idLog, Long idUsuario, String nombre, String dni,
                                      boolean permitido, String metodo, String detalle, Long fotoVersion) {
        Instant ahora = Instant.now();
        String hora = ahora.atZone(ZoneId.systemDefault()).toLocalTime().withNano(0).toString();
        ultimos.addLast(new Aviso(++seq, ahora, hora.substring(0, 5), tipo, idLog, idUsuario, nombre, dni, permitido,
                metodo, detalle, fotoVersion));
        while (ultimos.size() > GUARDADOS) {
            ultimos.removeFirst();
        }
        notifyAll();
    }

    // Permitido: cuánto le queda de cuota (lo que recepción mira primero). Denegado: lo que no lo deja pasar
    private static String detalleSocio(CheckInResponse ficha) {
        if (!ficha.isPermitido()) {
            List<String> faltas = ficha.getFaltas();
            if (faltas == null || faltas.isEmpty()) {
                return ficha.getMensaje() == null ? "Acceso denegado" : ficha.getMensaje();
            }
            return faltas.get(0) + (faltas.size() > 1 ? " (y " + (faltas.size() - 1) + " más)" : "");
        }
        if (ficha.getMensaje() != null && ficha.getMensaje().startsWith("Ingreso por excepción")) {
            return "Pasó por excepción";
        }
        Long dias = ficha.getDiasParaVencerCuota();
        if (dias == null) {
            return "Puede pasar";
        }
        if (dias < 0) {
            return "Cuota vencida: entra por días de gracia";
        }
        if (dias == 0) {
            return "La cuota vence hoy";
        }
        return dias == 1 ? "Le queda 1 día de cuota" : "Le quedan " + dias + " días de cuota";
    }

    private static String detallePersonal(CheckInResponse ficha) {
        if (ficha.isFichadaRepetida()) {
            return "Ya había marcado recién";
        }
        return "SALIDA".equals(ficha.getFichada()) ? "Salida del personal" : "Entrada del personal";
    }
}
