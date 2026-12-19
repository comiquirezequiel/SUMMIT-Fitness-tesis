package com.summit.backend.controller;

import com.summit.backend.service.facial.ConfiguracionFacial;
import com.summit.backend.service.facial.EventosFaciales;
import com.summit.backend.service.facial.PedidosCamara;
import com.summit.backend.service.facial.ReconocimientoFacialService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ingreso facial desde el panel (ADMIN y RECEPCION): lo que reconoce la cámara, el botón para prenderla y apagarla, el
 * préstamo para sacar fotos, el alta facial y el borrado de los datos faciales. Las rutas /socios/{idUsuario} sirven
 * también para los profesores; su alta y su borrado son solo del ADMIN (los demás reciben 403).
 */
@RestController
@RequestMapping("/api/facial")
@RequiredArgsConstructor
public class FacialController {

    private final ConfiguracionFacial configuracion;
    private final EventosFaciales eventos;
    private final ReconocimientoFacialService reconocimiento;
    private final PedidosCamara pedidos;

    /**
     * Lo que reconoció la cámara después del evento {@code desde}. Con desde=-1 (recién se abre la pantalla) no trae
     * eventos viejos: solo el número desde el que seguir. Con espera (segundos, hasta 25), si no hay nada nuevo deja la
     * consulta abierta y contesta apenas la cámara reconoce a alguien o cambia su estado: así la ficha aparece al instante.
     */
    @GetMapping("/eventos")
    public ResponseEntity<Map<String, Object>> eventos(@RequestParam(defaultValue = "-1") long desde,
                                                       @RequestParam(defaultValue = "0") int espera) {
        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("habilitado", configuracion.habilitado());
        if (configuracion.habilitado()) {
            EventosFaciales.Novedades novedades;
            try {
                Duration tope = Duration.ofSeconds(Math.max(0, Math.min(espera, EventosFaciales.ESPERA_MAXIMA.toSeconds())));
                novedades = eventos.esperar(desde, tope);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                novedades = eventos.desde(desde);
            }
            respuesta.put("sesion", novedades.sesion());
            respuesta.put("seq", novedades.seq());
            respuesta.put("camara", novedades.camara());
            respuesta.put("eventos", novedades.eventos());
        }
        return ResponseEntity.ok(respuesta);
    }

    /**
     * El botón de la cámara en Control de acceso. Body: {"encendida": false} la apaga (el servicio suelta la cámara y
     * deja de reconocer) y {"encendida": true} la vuelve a prender. Devuelve el estado y, si hace falta, un aviso.
     */
    @PostMapping("/camara")
    public ResponseEntity<ReconocimientoFacialService.CamaraDTO> encenderCamara(@RequestBody CamaraRequest request) {
        if (request.encendida() == null) {
            throw new IllegalArgumentException("Falta encendida (true o false)");
        }
        return ResponseEntity.ok(reconocimiento.encenderCamara(request.encendida()));
    }

    public record CamaraRequest(Boolean encendida) {}

    /**
     * Si el ingreso facial está prendido y se le puede pedir un alta a la cámara ahora, sin ninguna persona: lo usa la
     * pantalla "Nuevo socio", que ofrece el alta facial antes de que el socio exista.
     */
    @GetMapping("/disponibilidad")
    public ResponseEntity<ReconocimientoFacialService.DisponibilidadDTO> disponibilidad() {
        return ResponseEntity.ok(reconocimiento.disponibilidad());
    }

    /** Ingreso facial de la persona, para su ficha: si está enrolada, desde cuándo dio el consentimiento, si hay cámara. */
    @GetMapping("/socios/{idUsuario}")
    public ResponseEntity<ReconocimientoFacialService.EstadoSocioDTO> estadoSocio(@PathVariable Long idUsuario) {
        return ResponseEntity.ok(reconocimiento.estadoSocio(idUsuario));
    }

    /**
     * Alta facial (o volver a enrolar) con la cámara de recepción. Body: {"consentimiento": true, "usarComoFoto": true}.
     * Quién la pide sale del token y queda registrado con el consentimiento.
     */
    @PostMapping("/socios/{idUsuario}/alta")
    public ResponseEntity<PedidosCamara.PedidoDTO> pedirAlta(@PathVariable Long idUsuario, @RequestBody AltaRequest request,
                                                             Authentication auth) {
        return ResponseEntity.ok(reconocimiento.pedirAlta(idUsuario, Boolean.TRUE.equals(request.consentimiento()),
                Boolean.TRUE.equals(request.usarComoFoto()), auth.getName()));
    }

    public record AltaRequest(Boolean consentimiento, Boolean usarComoFoto) {}

    /**
     * La ventana "Foto del socio" pide prestada la cámara de recepción: el servicio la suelta y el navegador la abre (se
     * ve en vivo y se saca la foto con el botón). Se llama de nuevo para renovar el préstamo mientras la ventana sigue
     * abierta; si no, vence solo al minuto.
     */
    @PostMapping("/camara/prestamo")
    public ResponseEntity<ReconocimientoFacialService.CamaraDTO> prestarCamara() {
        return ResponseEntity.ok(reconocimiento.prestarCamara());
    }

    /** Se cerró la ventana de la foto: el reconocimiento vuelve a tomar la cámara. */
    @DeleteMapping("/camara/prestamo")
    public ResponseEntity<Void> devolverCamara() {
        reconocimiento.devolverCamara();
        return ResponseEntity.noContent().build();
    }

    /** Cómo sigue un pedido a la cámara (el panel pregunta cada medio segundo). */
    @GetMapping("/pedidos/{id}")
    public ResponseEntity<PedidosCamara.PedidoDTO> verPedido(@PathVariable String id) {
        return ResponseEntity.ok(pedidos.ver(id));
    }

    @DeleteMapping("/pedidos/{id}")
    public ResponseEntity<Void> cancelarPedido(@PathVariable String id) {
        pedidos.cancelar(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * La persona retira el consentimiento: se borran todos sus vectores (también pasa solo con la baja del socio o al
     * desactivar al profesor). Quién lo borra sale del token y queda registrado.
     */
    @DeleteMapping("/socios/{idUsuario}")
    public ResponseEntity<Map<String, Object>> borrarDatosFaciales(@PathVariable Long idUsuario, Authentication auth) {
        return ResponseEntity.ok(Map.of("borrados", reconocimiento.borrarDatosFaciales(idUsuario, auth.getName())));
    }
}
