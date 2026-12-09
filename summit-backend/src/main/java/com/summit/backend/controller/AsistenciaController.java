package com.summit.backend.controller;

import com.summit.backend.dto.CheckInResponse;
import com.summit.backend.service.AsistenciaPersonalService;
import com.summit.backend.service.AsistenciaService;
import com.summit.backend.service.AvisosIngreso;
import com.summit.backend.service.facial.EventosFaciales;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.NoSuchElementException;

/**
 * Controller del control de acceso en recepción (ingreso por DNI) y del historial de asistencia.
 */
@RestController
@RequestMapping("/api/asistencia")
@RequiredArgsConstructor
public class AsistenciaController {

    private final AsistenciaService asistenciaService;
    private final AsistenciaPersonalService asistenciaPersonalService;
    private final AvisosIngreso avisos;
    private final EventosFaciales eventosFaciales;

    /**
     * Body: {"dni": "...", "idLog": 123}. idLog (opcional): el intento denegado de la ficha en pantalla, cuando recepción
     * lo vuelve a verificar después de cobrar la cuota o terminar el congelamiento (se actualiza ese registro).
     */
    @PostMapping("/molinete/verificar")
    public ResponseEntity<?> verificarMolinete(@RequestBody VerificarRequest request) {
        CheckInResponse response;
        try {
            response = asistenciaService.verificarAccesoMolinete(request.dni(), request.idLog());
        } catch (NoSuchElementException noEsDeNadie) {
            avisos.dniDesconocido(request.dni());
            throw noEsDeNadie;
        }
        avisos.publicar(response);
        return ResponseEntity.status(response.isPermitido() ? 200 : 403).body(response);
    }

    public record VerificarRequest(String dni, Long idLog) {}

    /**
     * El aviso de la barra de arriba del panel: los ingresos registrados después de {@code desde} (DNI o cámara). Con
     * desde=-1 (recién se abre el panel), los últimos de hoy, como historial. Con espera (segundos, hasta 25), si no hay
     * nada nuevo deja la consulta abierta y contesta apenas se registra o se anula un ingreso.
     */
    @GetMapping("/avisos")
    public ResponseEntity<AvisosIngreso.Novedades> avisos(@RequestParam(defaultValue = "-1") long desde,
                                                          @RequestParam(defaultValue = "0") int espera) {
        try {
            return ResponseEntity.ok(avisos.esperar(desde, Duration.ofSeconds(Math.max(0, Math.min(espera, 25)))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ResponseEntity.ok(avisos.desde(desde));
        }
    }

    /**
     * Dejar pasar por excepción (cuota vencida o sin días del plan; nunca sin apto médico).
     * Body: {"dni": "...", "motivo": "...", "idLog": 123}. idLog: el intento denegado de la ficha en pantalla, que pasa a
     * ser el ingreso por excepción. Quién autoriza sale del token.
     */
    @PostMapping("/molinete/excepcion")
    public ResponseEntity<?> ingresoPorExcepcion(@RequestBody ExcepcionRequest request, Authentication auth) {
        CheckInResponse response = asistenciaService.registrarIngresoExcepcion(
                request.dni(), request.motivo(), auth.getName(), request.idLog());
        avisos.publicar(response);
        return ResponseEntity.ok(response);
    }

    public record ExcepcionRequest(String dni, String motivo, Long idLog) {}

    /**
     * Personal del gimnasio: recepción corrige en el momento un paso que el sistema tomó al revés ("Es una entrada" /
     * "Es una salida"). Body: {"idTurno": 12, "fichada": "SALIDA"} (lo que dice la ficha). Quién corrige sale del token.
     */
    @PostMapping("/molinete/invertir-fichada")
    public ResponseEntity<?> invertirFichada(@RequestBody InvertirFichadaRequest request, Authentication auth) {
        return ResponseEntity.ok(asistenciaPersonalService.invertirFichada(request.idTurno(), request.fichada(), auth.getName()));
    }

    public record InvertirFichadaRequest(Long idTurno, String fichada) {}

    /**
     * Anular un ingreso de hoy (la cámara reconoció mal a la persona, o se cargó el DNI de otro): no cuenta como día
     * usado. Body opcional: {"motivo": "..."}. Quién lo anula sale del token. Sale de la actividad de hoy y del aviso de
     * la barra, y la cámara deja de tomar a ese socio como "el que recién pasó": si sale de cuadro y vuelve, lo registra
     * de nuevo. También deshace el paso de un profesor que tomó la cámara (su entrada o su salida), en los primeros
     * minutos; los demás pasos del personal se corrigen en Asistencia del personal.
     */
    @PostMapping("/ingresos/{idLog}/anular")
    public ResponseEntity<?> anularIngreso(@PathVariable Long idLog, @RequestBody(required = false) AnularRequest request,
                                           Authentication auth) {
        AsistenciaService.AnulacionDTO anulacion = asistenciaPersonalService.esPasoDelPersonal(idLog)
                ? asistenciaPersonalService.anularPasoDeCamara(idLog, auth.getName())
                : asistenciaService.anularIngreso(idLog, request == null ? null : request.motivo(), auth.getName());
        avisos.anulado(anulacion.idLog());
        eventosFaciales.olvidar(anulacion.idUsuario());
        return ResponseEntity.ok(anulacion);
    }

    public record AnularRequest(String motivo) {}

    @GetMapping("/historial/{idUsuario}")
    public ResponseEntity<?> historial(@PathVariable Long idUsuario,
                                       @RequestParam(required = false, defaultValue = "200") int cantidad) {
        // Los más recientes (por defecto 200, como máximo 1000): sin tope, un socio de años devolvía todo
        return ResponseEntity.ok(asistenciaService.historial(idUsuario, cantidad));
    }
}
