package com.summit.backend.service.facial;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Lo que la cámara le cuenta a recepción, en memoria: los últimos ingresos reconocidos (si no reconoce a alguien, no
 * avisa nada) y el estado del servicio de la cámara. La pantalla de recepción deja una consulta abierta
 * (GET /api/facial/eventos?desde=N&espera=25, ver {@link #esperar}) que contesta apenas hay algo nuevo, y muestra la ficha
 * del socio como si se hubiera cargado su DNI.
 *
 * <p>No se guarda nada en la base: lo que queda registrado es el ingreso en logs_asistencia. Si el backend se
 * reinicia, cambia la "sesión" y la pantalla vuelve a empezar a contar.</p>
 */
@Component
public class EventosFaciales {

    public static final String INGRESO = "INGRESO";
    // Fase que manda el servicio cuando anda pero su cámara no entrega imágenes (desenchufada, la usa otro programa)
    public static final String SIN_CAMARA = "SIN_CAMARA";
    // Fases del servicio: recepción la apagó desde el panel (soltó la cámara) / está abriendo la cámara
    public static final String APAGADA = "APAGADA";
    public static final String INICIANDO = "INICIANDO";
    // Lo último que manda el servicio al cerrarse: desde ahí se lo da por desconectado, sin esperar SIN_CONTACTO
    public static final String SERVICIO_CERRADO = "APAGADO";
    // El servicio anda y tiene cámara, pero el reconocimiento da error cuadro tras cuadro
    public static final String FALLA = "FALLA";
    // Mientras el servicio hace el alta facial que pidió recepción (con la cámara prendida o apagada)
    public static final String ATENDIENDO_PEDIDO = "PEDIDO";

    /**
     * Lo que muestra el botón de la cámara en recepción: PRENDIDA (verde), APAGADA (rojo), PRENDIENDO o APAGANDO
     * (mientras el servicio cumple lo que se pidió desde el panel), SIN_CAMARA (el servicio anda pero la cámara no da
     * imagen), SIN_SERVICIO (el programa de la cámara no está corriendo), PRESTADA (la soltó un momento para que el
     * panel saque la foto de un socio viendo la cámara en vivo), ALTA (está haciendo un alta facial: si estaba
     * apagada, la prendió solo para eso y después la vuelve a apagar) y FALLA (tiene cámara, pero el reconocimiento da
     * error y no reconoce a nadie).
     */
    public enum Boton { PRENDIDA, PRENDIENDO, APAGANDO, APAGADA, SIN_CAMARA, SIN_SERVICIO, PRESTADA, ALTA, FALLA }

    /** Lo que el servicio tiene que hacer con la cámara (encabezado X-Summit-Camara). */
    public static final String PEDIDA_ENCENDIDA = "ENCENDIDA";
    public static final String PEDIDA_APAGADA = "APAGADA";
    public static final String PEDIDA_PRESTADA = "PRESTADA";

    private static final int GUARDADOS = 50;
    // Un evento más viejo que esto ya no se muestra: la persona ya pasó (por ejemplo, la pestaña estaba dormida)
    private static final Duration VIGENCIA = Duration.ofSeconds(20);
    // Sin noticias del servicio de la cámara durante este tiempo se lo da por desconectado (manda una cada 5 s)
    private static final Duration SIN_CONTACTO = Duration.ofSeconds(15);
    // Lo que se espera a que el servicio cumpla un "prender" o "apagar" (o a que arranque, si lo abrió el backend).
    // Después se muestra lo que de verdad pasa
    private static final Duration ESPERA_CAMBIO = Duration.ofSeconds(60);

    public record Evento(long seq, String tipo, Instant fecha, Object datos) {}

    /** encendida: lo que pidió recepción (el servicio la sigue). boton: cómo se ve el botón de la cámara. */
    public record EstadoCamara(boolean conectada, String fase, String mensaje, boolean encendida, Boton boton) {}

    public record Novedades(String sesion, long seq, EstadoCamara camara, List<Evento> eventos) {}

    // Lo más que una consulta del panel queda abierta esperando novedades (ver esperar)
    public static final Duration ESPERA_MAXIMA = Duration.ofSeconds(25);
    // Mientras espera, cada cuánto vuelve a mirar el estado: algunos cambios del botón dependen solo del paso del tiempo
    // (el servicio dejó de dar señales, venció el préstamo de la cámara)
    private static final long REVISAR_MS = 1000;

    private final String sesion = UUID.randomUUID().toString();
    private final Deque<Evento> ultimos = new ArrayDeque<>();
    private long seq;
    private volatile String fase;
    private volatile String mensaje;
    private volatile Instant ultimoContacto;
    // Prendida o apagada desde el panel. Arranca prendida (también si se reinicia el backend)
    private volatile boolean encendida = true;
    private volatile Instant cambio;
    private volatile Instant arranque;
    // Prestada al panel para una foto hasta este momento (la ventana de la foto lo renueva mientras está abierta: si se
    // cierra el navegador sin devolverla, vuelve sola)
    private volatile Instant prestadaHasta;
    // Socios a los que recepción les anuló un ingreso: el servicio se entera con su próxima consulta y los puede volver
    // a registrar (si no, por un minuto los toma como "la misma persona que sigue enfrente")
    private final Set<Long> olvidar = new LinkedHashSet<>();

    public synchronized void publicar(String tipo, Object datos) {
        ultimos.addLast(new Evento(++seq, tipo, Instant.now(), datos));
        while (ultimos.size() > GUARDADOS) {
            ultimos.removeFirst();
        }
        contacto();
        notifyAll();
    }

    /** Los eventos posteriores a {@code desde}. Con desde negativo (la pantalla recién se abre) no trae ninguno. */
    public synchronized Novedades desde(long desde) {
        Instant limite = Instant.now().minus(VIGENCIA);
        List<Evento> nuevos = desde < 0 ? List.of()
                : ultimos.stream().filter(e -> e.seq() > desde && e.fecha().isAfter(limite)).toList();
        return new Novedades(sesion, seq, estado(), nuevos);
    }

    /**
     * Como {@link #desde}, pero si no hay nada nuevo deja la consulta abierta hasta {@code espera}: contesta en el
     * momento en que llega un evento o cambia el estado de la cámara (long polling). Así recepción ve la ficha apenas la
     * cámara reconoce a alguien, sin preguntar a cada rato. Con desde negativo, o de otra sesión del backend, contesta ya.
     */
    public synchronized Novedades esperar(long desde, Duration espera) throws InterruptedException {
        Novedades actual = desde(desde);
        if (desde < 0 || desde > seq || !actual.eventos().isEmpty()) {
            return actual;
        }
        EstadoCamara inicial = actual.camara();
        long limite = System.nanoTime() + espera.toNanos();
        while (true) {
            long restanMs = (limite - System.nanoTime()) / 1_000_000;
            if (restanMs <= 0) {
                return actual;
            }
            wait(Math.min(restanMs, REVISAR_MS));
            actual = desde(desde);
            if (!actual.eventos().isEmpty() || !actual.camara().equals(inicial)) {
                return actual;
            }
        }
    }

    /** Cambió algo que se ve en el panel: las consultas que esperan contestan ya. */
    private synchronized void avisarCambio() {
        notifyAll();
    }

    public void actualizarEstado(String fase, String mensaje) {
        this.fase = fase;
        this.mensaje = mensaje;
        contacto();
        avisarCambio();
    }

    private void contacto() {
        ultimoContacto = Instant.now();
    }

    /**
     * Recepción prende o apaga la cámara desde el panel. El servicio se entera en menos de un segundo (encabezado
     * X-Summit-Camara de sus consultas) y suelta la cámara o la vuelve a abrir.
     */
    public void encender(boolean valor) {
        encendida = valor;
        cambio = Instant.now();
        avisarCambio();
    }

    public boolean encendida() {
        return encendida;
    }

    /** El backend abrió el programa de la cámara (ArranqueCamara): mientras arranca, el botón muestra "prendiendo". */
    public void arrancado() {
        arranque = Instant.now();
        avisarCambio();
    }

    public boolean arrancadoHacePoco() {
        return reciente(arranque);
    }

    /** La ventana "Foto del socio" del panel pide la cámara: el servicio la suelta para que la abra el navegador. */
    public void prestar(Duration duracion) {
        prestadaHasta = Instant.now().plus(duracion);
        avisarCambio();
    }

    /** Se cerró la ventana de la foto: el servicio vuelve a tomar la cámara (el botón muestra "prendiendo"). */
    public void devolver() {
        if (prestadaHasta != null) {
            prestadaHasta = null;
            cambio = Instant.now();
            avisarCambio();
        }
    }

    public boolean prestada() {
        Instant hasta = prestadaHasta;
        return hasta != null && Instant.now().isBefore(hasta);
    }

    /** ENCENDIDA, APAGADA o PRESTADA: lo que se le contesta al servicio en cada consulta. */
    public String camaraPedida() {
        return !encendida ? PEDIDA_APAGADA : prestada() ? PEDIDA_PRESTADA : PEDIDA_ENCENDIDA;
    }

    /** Recepción anuló un ingreso del socio: el servicio de la cámara lo puede volver a registrar. */
    public synchronized void olvidar(Long idUsuario) {
        if (idUsuario != null) {
            olvidar.add(idUsuario);
        }
    }

    /** Los socios a olvidar desde la consulta anterior (encabezado X-Summit-Olvidar). Se entregan una sola vez. */
    public synchronized List<Long> tomarOlvidados() {
        List<Long> ids = List.copyOf(olvidar);
        olvidar.clear();
        return ids;
    }

    private static boolean reciente(Instant momento) {
        return momento != null && momento.isAfter(Instant.now().minus(ESPERA_CAMBIO));
    }

    public EstadoCamara estado() {
        Instant ultimo = ultimoContacto;
        boolean conectada = ultimo != null && ultimo.isAfter(Instant.now().minus(SIN_CONTACTO))
                && !SERVICIO_CERRADO.equals(fase);
        String faseActual = conectada ? fase : null;
        return new EstadoCamara(conectada, faseActual, conectada ? mensaje : null, encendida,
                boton(conectada, faseActual));
    }

    private Boton boton(boolean conectada, String faseActual) {
        boolean soltada = APAGADA.equals(faseActual);
        if (conectada && ATENDIENDO_PEDIDO.equals(faseActual)) {
            return Boton.ALTA;
        }
        if (!encendida) {
            if (!conectada || soltada) {
                return Boton.APAGADA;
            }
            return reciente(cambio) ? Boton.APAGANDO : Boton.PRENDIDA;
        }
        if (prestada()) {
            return Boton.PRESTADA;
        }
        if (!conectada) {
            return reciente(arranque) ? Boton.PRENDIENDO : Boton.SIN_SERVICIO;
        }
        if (INICIANDO.equals(faseActual)) {
            return Boton.PRENDIENDO;
        }
        if (soltada) {
            // Recién prendida, devuelta o vencido el préstamo de la foto: el servicio la está volviendo a abrir
            Instant hasta = prestadaHasta;
            return reciente(cambio) || reciente(hasta) ? Boton.PRENDIENDO : Boton.APAGADA;
        }
        if (FALLA.equals(faseActual)) {
            return Boton.FALLA;
        }
        return SIN_CAMARA.equals(faseActual) ? Boton.SIN_CAMARA : Boton.PRENDIDA;
    }
}
