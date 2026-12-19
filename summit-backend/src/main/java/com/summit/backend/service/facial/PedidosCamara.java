package com.summit.backend.service.facial;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Lo que el panel le pide a la cámara: el alta facial de un socio o de un profesor. La cámara la tiene el servicio summit-facial (un
 * solo programa puede usarla a la vez) y los vectores los calcula él, así que el panel no la abre: deja el pedido acá,
 * el servicio lo toma, guía al socio y devuelve el resultado, y el panel va mostrando cómo sigue. (La foto del socio, en
 * cambio, la saca el navegador: el servicio le presta la cámara, ver EventosFaciales.prestar.)
 *
 * <p>Hay una sola cámara: un pedido a la vez. Todo queda en memoria.</p>
 */
@Component
public class PedidosCamara {

    public enum Tipo { ALTA }

    public enum Estado { PENDIENTE, EN_CURSO, LISTO, ERROR, CANCELADO }

    // Si el servicio no lo toma en este tiempo, no está andando
    private static final Duration ESPERA_TOMAR = Duration.ofSeconds(15);
    // Sin noticias del servicio en medio de un pedido: se colgó o se cerró
    private static final Duration ESPERA_PROGRESO = Duration.ofSeconds(30);
    // Lo que tarda como máximo recepción en ver el resultado
    private static final Duration VIGENCIA_RESULTADO = Duration.ofMinutes(5);

    /**
     * aviso: algo que conviene mirar de un alta que salió bien (la cara se parece a la de otra persona), o null.
     * conFoto: el alta salió bien y la mejor captura quedó además como foto del socio.
     */
    public record PedidoDTO(String id, Tipo tipo, Estado estado, String mensaje, int capturas, int total,
                            Long idUsuario, String nombre, String resultado, String aviso, boolean conFoto) {}

    private static final class Pedido {
        final String id = UUID.randomUUID().toString();
        final Tipo tipo;
        final Long idUsuario;
        final String nombre;
        final boolean usarComoFoto;
        final Long idQuien; // quién lo pidió
        Estado estado = Estado.PENDIENTE;
        String mensaje = "Esperando la cámara...";
        int capturas;
        int total;
        String resultado;
        String aviso;
        boolean conFoto;
        Instant actualizado = Instant.now();

        Pedido(Tipo tipo, Long idUsuario, String nombre, boolean usarComoFoto, Long idQuien) {
            this.tipo = tipo;
            this.idUsuario = idUsuario;
            this.nombre = nombre;
            this.usarComoFoto = usarComoFoto;
            this.idQuien = idQuien;
        }

        boolean activo() {
            return estado == Estado.PENDIENTE || estado == Estado.EN_CURSO;
        }

        PedidoDTO dto() {
            return new PedidoDTO(id, tipo, estado, mensaje, capturas, total, idUsuario, nombre, resultado, aviso,
                    conFoto);
        }
    }

    private Pedido actual;

    public synchronized PedidoDTO crear(Tipo tipo, Long idUsuario, String nombre, boolean usarComoFoto, Long idQuien) {
        vencer();
        if (actual != null && actual.activo()) {
            throw new IllegalStateException("La cámara está ocupada con el alta facial de " + actual.nombre
                    + ": esperá a que termine");
        }
        actual = new Pedido(tipo, idUsuario, nombre, usarComoFoto, idQuien);
        return actual.dto();
    }

    /** Recepción pregunta cómo sigue. */
    public synchronized PedidoDTO ver(String id) {
        vencer();
        return buscar(id).dto();
    }

    /** El servicio de la cámara pregunta si hay algo para hacer: el pendiente pasa a "en curso". */
    public synchronized PedidoDTO tomarPendiente() {
        vencer();
        if (actual == null || actual.estado != Estado.PENDIENTE) {
            return null;
        }
        actual.estado = Estado.EN_CURSO;
        actual.mensaje = "Pedile que mire la cámara";
        actual.actualizado = Instant.now();
        return actual.dto();
    }

    public synchronized void progreso(String id, String mensaje, int capturas, int total) {
        Pedido p = enCurso(id);
        p.mensaje = mensaje;
        p.capturas = capturas;
        p.total = total;
        p.actualizado = Instant.now();
    }

    /** Datos del pedido que hacen falta para terminarlo (y que el servicio de la cámara no tiene por qué saber). */
    public synchronized boolean usarComoFoto(String id) {
        return enCurso(id).usarComoFoto;
    }

    public synchronized Long idUsuario(String id) {
        return enCurso(id).idUsuario;
    }

    public synchronized Long idQuien(String id) {
        return enCurso(id).idQuien;
    }

    public synchronized Tipo tipo(String id) {
        return enCurso(id).tipo;
    }

    public synchronized void terminar(String id, String resultado, String aviso, boolean conFoto) {
        Pedido p = enCurso(id);
        p.estado = Estado.LISTO;
        p.resultado = resultado;
        p.aviso = aviso;
        p.conFoto = conFoto;
        p.mensaje = resultado;
        p.actualizado = Instant.now();
    }

    /** Si hay un alta esperando o en curso (entonces la cámara no se puede prestar para una foto). */
    public synchronized boolean hayActivo() {
        vencer();
        return actual != null && actual.activo();
    }

    public synchronized void fallar(String id, String mensaje) {
        Pedido p = enCurso(id);
        p.estado = Estado.ERROR;
        p.mensaje = mensaje;
        p.actualizado = Instant.now();
    }

    public synchronized void cancelar(String id) {
        Pedido p = buscar(id);
        if (p.activo()) {
            p.estado = Estado.CANCELADO;
            p.mensaje = "Cancelado";
            p.actualizado = Instant.now();
        }
    }

    /** Recepción apagó la cámara: el pedido que estaba esperando o en curso se cancela (el servicio deja de capturar). */
    public synchronized void cancelarActivo(String motivo) {
        if (actual != null && actual.activo()) {
            actual.estado = Estado.CANCELADO;
            actual.mensaje = motivo;
            actual.actualizado = Instant.now();
        }
    }

    private Pedido buscar(String id) {
        if (actual == null || !actual.id.equals(id)) {
            throw new NoSuchElementException("El pedido a la cámara ya no existe");
        }
        return actual;
    }

    // Para el servicio de la cámara: si recepción lo canceló o venció, que deje de capturar
    private Pedido enCurso(String id) {
        vencer();
        Pedido p = buscar(id);
        if (p.estado != Estado.EN_CURSO) {
            throw new IllegalStateException(p.estado == Estado.CANCELADO ? "Recepción canceló el pedido"
                    : "El pedido ya terminó (" + p.estado + ")");
        }
        return p;
    }

    private void vencer() {
        if (actual == null) {
            return;
        }
        Duration desde = Duration.between(actual.actualizado, Instant.now());
        if (actual.estado == Estado.PENDIENTE && desde.compareTo(ESPERA_TOMAR) > 0) {
            actual.estado = Estado.ERROR;
            actual.mensaje = "El servicio de la cámara no tomó el pedido: revisá que esté andando (summit-facial)";
            actual.actualizado = Instant.now();
        } else if (actual.estado == Estado.EN_CURSO && desde.compareTo(ESPERA_PROGRESO) > 0) {
            actual.estado = Estado.ERROR;
            actual.mensaje = "La cámara dejó de responder en medio del pedido";
            actual.actualizado = Instant.now();
        } else if (!actual.activo() && desde.compareTo(VIGENCIA_RESULTADO) > 0) {
            actual = null;
        }
    }
}
