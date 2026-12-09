package com.summit.backend.controller;

import com.summit.backend.service.facial.EventosFaciales;
import com.summit.backend.service.facial.PedidosCamara;
import com.summit.backend.service.facial.ReconocimientoFacialService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * API del servicio de la cámara (summit-facial). Solo la usa ese servicio, identificado con FACIAL_TOKEN
 * (DispositivoFacialFilter): ningún usuario del panel puede llamarla.
 */
@RestController
@RequestMapping("/api/facial/dispositivo")
@RequiredArgsConstructor
public class FacialDispositivoController {

    private final ReconocimientoFacialService reconocimiento;
    private final EventosFaciales eventos;
    private final PedidosCamara pedidos;

    /** Todos los vectores, descifrados, agrupados por persona (socios y profesores). */
    @GetMapping("/plantillas")
    public ResponseEntity<ReconocimientoFacialService.GaleriaDTO> plantillas() {
        return ResponseEntity.ok(reconocimiento.galeria());
    }

    /** Si cambió, el servicio vuelve a pedir las plantillas. */
    @GetMapping("/version")
    public ResponseEntity<Map<String, String>> version() {
        return ResponseEntity.ok(Map.of("version", reconocimiento.version()));
    }

    /** Body: {"dni": "...", "vectores": ["base64", ...], "consentimiento": true} */
    @PostMapping("/alta")
    public ResponseEntity<ReconocimientoFacialService.AltaDTO> alta(@RequestBody AltaRequest request) {
        return ResponseEntity.ok(reconocimiento.enrolar(request.dni(), request.vectores(),
                Boolean.TRUE.equals(request.consentimiento())));
    }

    public record AltaRequest(String dni, List<String> vectores, Boolean consentimiento) {}

    /**
     * Body: {"idUsuario": 12, "puntaje": 0.78, "vectorReciente": "base64" | null}. Siempre 200 con la ficha, aunque
     * el ingreso se deniegue: para la cámara no es un error. De un profesor, la ficha dice si fue su entrada o su salida.
     */
    @PostMapping("/ingreso")
    public ResponseEntity<ReconocimientoFacialService.IngresoFacialDTO> ingreso(@RequestBody IngresoRequest request) {
        if (request.idUsuario() == null || request.puntaje() == null) {
            throw new IllegalArgumentException("Faltan idUsuario y puntaje");
        }
        return ResponseEntity.ok(reconocimiento.ingreso(request.idUsuario(), request.puntaje(), request.vectorReciente()));
    }

    public record IngresoRequest(Long idUsuario, Double puntaje, String vectorReciente) {}

    /**
     * Body: {"fase": "ESCANEANDO", "mensaje": "Escaneando..."}. También sirve para saber que el servicio sigue vivo.
     * Como /pedido, responde en el encabezado X-Summit-Camara si recepción la quiere prendida o apagada.
     */
    @PostMapping("/estado")
    public ResponseEntity<Void> estado(@RequestBody EstadoRequest request) {
        eventos.actualizarEstado(recortar(request.fase(), 20), recortar(request.mensaje(), 100));
        return ResponseEntity.noContent().headers(encabezados()).build();
    }

    /**
     * Lo que el servicio tiene que hacer con la cámara (pregunta cada segundo): ENCENDIDA; APAGADA (recepción la apagó
     * con el botón) o PRESTADA (la ventana de la foto del panel la está usando). En los dos últimos casos la suelta.
     */
    public static final String ENCABEZADO_CAMARA = "X-Summit-Camara";

    /**
     * Los socios (idUsuario, separados por coma) a los que recepción les anuló un ingreso desde la consulta anterior:
     * el servicio los puede volver a registrar en cuanto salgan de cuadro y vuelvan. Solo va si hay alguno.
     */
    public static final String ENCABEZADO_OLVIDAR = "X-Summit-Olvidar";

    private HttpHeaders encabezados() {
        HttpHeaders encabezados = new HttpHeaders();
        encabezados.set(ENCABEZADO_CAMARA, eventos.camaraPedida());
        List<Long> olvidados = eventos.tomarOlvidados();
        if (!olvidados.isEmpty()) {
            encabezados.set(ENCABEZADO_OLVIDAR, olvidados.stream().map(String::valueOf)
                    .collect(Collectors.joining(",")));
        }
        return encabezados;
    }

    public record EstadoRequest(String fase, String mensaje) {}

    // ---- Pedidos de recepción (alta facial): el servicio pregunta, los atiende y devuelve el resultado ----

    /**
     * El pedido pendiente (pasa a "en curso"), o 204 si no hay ninguno. En el encabezado X-Summit-Camara va si
     * recepción quiere la cámara prendida o apagada: así el servicio se entera en menos de un segundo. Con la cámara
     * apagada el alta se entrega igual (el servicio la prende solo para eso); prestada para una foto, no.
     */
    @GetMapping("/pedido")
    public ResponseEntity<PedidosCamara.PedidoDTO> pedido() {
        boolean prestada = EventosFaciales.PEDIDA_PRESTADA.equals(eventos.camaraPedida());
        PedidosCamara.PedidoDTO pedido = prestada ? null : pedidos.tomarPendiente();
        return pedido == null ? ResponseEntity.noContent().headers(encabezados()).build()
                : ResponseEntity.ok().headers(encabezados()).body(pedido);
    }

    /** Body: {"mensaje": "Mirá de frente a la cámara", "capturas": 2, "total": 5}. Si recepción canceló, 400. */
    @PostMapping("/pedidos/{id}/progreso")
    public ResponseEntity<Void> progreso(@PathVariable String id, @RequestBody ProgresoRequest request) {
        pedidos.progreso(id, recortar(request.mensaje(), 120), request.capturas(), request.total());
        eventos.actualizarEstado(EventosFaciales.ATENDIENDO_PEDIDO, "Atendiendo un pedido de recepción");
        return ResponseEntity.noContent().build();
    }

    public record ProgresoRequest(String mensaje, int capturas, int total) {}

    /**
     * Body: {"vectores": ["base64", ...], "foto": "base64 de un JPG" | null, "parecidos": [{"idUsuario": 9,
     * "similitud": 0.52}]}. parecidos: otras personas ya enroladas con una cara parecida (puede faltar).
     */
    @PostMapping("/pedidos/{id}/alta")
    public ResponseEntity<Void> completarAlta(@PathVariable String id, @RequestBody CompletarAltaRequest request) {
        try {
            reconocimiento.completarAlta(id, request.vectores(), request.foto(), request.parecidos());
        } catch (RuntimeException e) {
            fallarSiSigue(id, "No se pudo guardar el alta: " + e.getMessage());
            throw e;
        }
        return ResponseEntity.noContent().build();
    }

    public record CompletarAltaRequest(List<String> vectores, String foto,
                                       List<ReconocimientoFacialService.ParecidoDTO> parecidos) {}

    /** Body: {"mensaje": "..."}: el servicio no pudo (no se logró un alta pareja, se acabó el tiempo...). */
    @PostMapping("/pedidos/{id}/error")
    public ResponseEntity<Void> error(@PathVariable String id, @RequestBody ErrorRequest request) {
        pedidos.fallar(id, recortar(request.mensaje(), 200));
        return ResponseEntity.noContent().build();
    }

    public record ErrorRequest(String mensaje) {}

    private void fallarSiSigue(String id, String mensaje) {
        try {
            pedidos.fallar(id, recortar(mensaje, 200));
        } catch (RuntimeException yaTerminado) {
            // canceló recepción o venció: queda como estaba
        }
    }

    private static String recortar(String texto, int largo) {
        return texto == null || texto.length() <= largo ? texto : texto.substring(0, largo);
    }
}
