package com.summit.backend.controller;

import com.summit.backend.service.SuscripcionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Controller de suscripciones: solo consulta. Una membresía se crea o se extiende únicamente al registrar un cobro
 * (PagoService): acá no hay alta, para que no se pueda extender una membresía sin un pago que quede en la caja.
 */
@RestController
@RequestMapping("/api/suscripciones")
@RequiredArgsConstructor
public class SuscripcionController {

    private final SuscripcionService suscripcionService;

    @GetMapping("/socio/{idUsuario}")
    public ResponseEntity<?> listarPorSocio(@PathVariable Long idUsuario) {
        return ResponseEntity.ok(suscripcionService.listarPorSocio(idUsuario));
    }

    @GetMapping("/verificar/{idUsuario}")
    public ResponseEntity<?> verificarCuota(@PathVariable Long idUsuario) {
        boolean alDia = suscripcionService.verificarCuotaAlDia(idUsuario);
        return ResponseEntity.ok(Map.of("cuotaAlDia", alDia));
    }
}
