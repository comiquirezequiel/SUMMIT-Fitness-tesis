package com.summit.backend.controller;

import com.summit.backend.dto.ImportacionSociosDTO;
import com.summit.backend.dto.SocioRequestDTO;
import com.summit.backend.dto.SocioResponseDTO;
import com.summit.backend.dto.SocioUpdateRequestDTO;
import com.summit.backend.service.ImportacionSociosService;
import com.summit.backend.service.SocioService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Controller para la gestión de Socios.
 * Alta, edición y baja: ADMIN y RECEPCION. Consulta: también el PROFESOR, con la ficha reducida (configurado en SecurityConfig).
 */
@RestController
@RequestMapping("/api/socios")
@RequiredArgsConstructor
public class SocioController {

    private final SocioService socioService;
    private final ImportacionSociosService importacionSociosService;

    // El PROFESOR también consulta los socios (constructor de rutinas, aptos): recibe la ficha sin contacto ni cobros
    @GetMapping
    public ResponseEntity<List<SocioResponseDTO>> listarSocios(Authentication auth) {
        List<SocioResponseDTO> socios = socioService.listarTodos();
        return ResponseEntity.ok(esProfesor(auth) ? socios.stream().map(SocioResponseDTO::paraEntrenamiento).toList() : socios);
    }

    @GetMapping("/{id}")
    public ResponseEntity<SocioResponseDTO> buscarSocio(@PathVariable Long id, Authentication auth) {
        SocioResponseDTO socio = socioService.buscarPorId(id);
        return ResponseEntity.ok(esProfesor(auth) ? socio.paraEntrenamiento() : socio);
    }

    private static boolean esProfesor(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE_PROFESOR".equals(a.getAuthority()));
    }

    @PostMapping
    public ResponseEntity<SocioResponseDTO> crearSocio(@Valid @RequestBody SocioRequestDTO request) {
        SocioResponseDTO nuevoSocio = socioService.crearSocio(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(nuevoSocio);
    }

    /**
     * Importa socios desde una planilla (solo ADMIN: lo exige SecurityConfig). Devuelve el resultado de cada fila:
     * CREADO, EXISTE (ese DNI ya estaba) o ERROR, con el motivo.
     */
    @PostMapping("/importar")
    public ResponseEntity<List<ImportacionSociosDTO.Resultado>> importar(@RequestBody ImportacionSociosDTO.Pedido pedido) {
        return ResponseEntity.ok(importacionSociosService.importar(pedido.filas()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SocioResponseDTO> actualizarSocio(
            @PathVariable Long id, 
            @Valid @RequestBody SocioUpdateRequestDTO request) {
        return ResponseEntity.ok(socioService.actualizarSocio(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> cancelarSocio(@PathVariable Long id, Authentication auth) {
        String aviso = socioService.cancelarSocio(id, auth.getName());
        Map<String, String> respuesta = new java.util.LinkedHashMap<>();
        respuesta.put("mensaje", "Socio cancelado correctamente (baja lógica)");
        if (aviso != null) {
            respuesta.put("aviso", aviso);
        }
        return ResponseEntity.ok(respuesta);
    }

    @PatchMapping("/{id}/reactivar")
    public ResponseEntity<SocioResponseDTO> reactivarSocio(@PathVariable Long id) {
        return ResponseEntity.ok(socioService.reactivarSocio(id));
    }
}
