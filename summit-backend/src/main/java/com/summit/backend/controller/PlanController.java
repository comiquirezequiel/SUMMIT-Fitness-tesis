package com.summit.backend.controller;

import com.summit.backend.dto.PlanRequestDTO;
import jakarta.validation.Valid;
import com.summit.backend.service.PlanService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Controller de planes del gimnasio.
 */
@RestController
@RequestMapping("/api/planes")
@RequiredArgsConstructor
public class PlanController {

    private final PlanService planService;

    @GetMapping
    public ResponseEntity<?> listar() {
        return ResponseEntity.ok(planService.listar());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(planService.buscarPorId(id));
    }

    @PostMapping
    public ResponseEntity<?> crear(@Valid @RequestBody PlanRequestDTO plan) {
        return ResponseEntity.status(HttpStatus.CREATED).body(planService.crear(plan));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> actualizar(@PathVariable Long id, @Valid @RequestBody PlanRequestDTO plan) {
        PlanService.PlanActualizado resultado = planService.actualizarConAviso(id, plan);
        // Si algún débito automático no tomó el precio nuevo, el admin se entera (encabezado: el cuerpo sigue siendo el plan)
        ResponseEntity.BodyBuilder respuesta = ResponseEntity.ok();
        if (resultado.avisoDebitos() != null) {
            respuesta.header("X-Aviso", java.net.URLEncoder.encode(resultado.avisoDebitos(), java.nio.charset.StandardCharsets.UTF_8)
                    .replace("+", "%20"));
        }
        return respuesta.body(resultado.plan());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> desactivar(@PathVariable Long id) {
        planService.desactivar(id);
        return ResponseEntity.ok(Map.of("mensaje", "Plan desactivado"));
    }
}
