package com.summit.backend.controller;

import com.summit.backend.dto.CheckInResponse;
import com.summit.backend.service.AsistenciaPersonalService;
import com.summit.backend.service.AsistenciaService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * Controller del control de acceso en recepción (ingreso por DNI) y del historial de asistencia.
 */
@RestController
@RequestMapping("/api/asistencia")
@RequiredArgsConstructor
public class AsistenciaController {

    private final AsistenciaService asistenciaService;
    private final AsistenciaPersonalService asistenciaPersonalService;

    /**
     * Body: {"dni": "...", "idLog": 123}. idLog (opcional): el intento denegado de la ficha en pantalla, cuando recepción
     * lo vuelve a verificar después de cobrar la cuota o terminar el congelamiento (se actualiza ese registro).
     */
    @PostMapping("/molinete/verificar")
    public ResponseEntity<?> verificarMolinete(@RequestBody VerificarRequest request) {
        CheckInResponse response = asistenciaService.verificarAccesoMolinete(request.dni(), request.idLog());
        return ResponseEntity.status(response.isPermitido() ? 200 : 403).body(response);
    }

    public record VerificarRequest(String dni, Long idLog) {}

    /**
     * Dejar pasar por excepción (cuota vencida o sin días del plan; nunca sin apto médico).
     * Body: {"dni": "...", "motivo": "...", "idLog": 123}. idLog: el intento denegado de la ficha en pantalla, que pasa a
     * ser el ingreso por excepción. Quién autoriza sale del token.
     */
    @PostMapping("/molinete/excepcion")
    public ResponseEntity<?> ingresoPorExcepcion(@RequestBody ExcepcionRequest request, Authentication auth) {
        return ResponseEntity.ok(asistenciaService.registrarIngresoExcepcion(
                request.dni(), request.motivo(), auth.getName(), request.idLog()));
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

    @GetMapping("/historial/{idUsuario}")
    public ResponseEntity<?> historial(@PathVariable Long idUsuario,
                                       @RequestParam(required = false, defaultValue = "200") int cantidad) {
        // Los más recientes (por defecto 200, como máximo 1000): sin tope, un socio de años devolvía todo
        return ResponseEntity.ok(asistenciaService.historial(idUsuario, cantidad));
    }
}
