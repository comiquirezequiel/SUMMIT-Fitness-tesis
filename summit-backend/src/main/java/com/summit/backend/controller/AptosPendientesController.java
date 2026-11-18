package com.summit.backend.controller;

import com.summit.backend.dto.AptoPendienteDTO;
import com.summit.backend.service.CertificadoMedicoService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Aptos a revisar: los certificados médicos que quedaron pendientes para que los lea un profesor.
 * Los ven ADMIN, RECEPCION y PROFESOR (SecurityConfig); se resuelven con el PATCH de estado de cada certificado
 * (CertificadoMedicoController).
 */
@RestController
@RequestMapping("/api/certificados/pendientes")
@RequiredArgsConstructor
public class AptosPendientesController {

    private final CertificadoMedicoService certificadoMedicoService;

    @GetMapping
    public ResponseEntity<List<AptoPendienteDTO>> listar() {
        return ResponseEntity.ok(certificadoMedicoService.pendientesDeRevision());
    }

    /** Para el contador del menú: {"pendientes": 3}. */
    @GetMapping("/cantidad")
    public ResponseEntity<Map<String, Long>> cantidad() {
        return ResponseEntity.ok(Map.of("pendientes", certificadoMedicoService.cantidadPendientesDeRevision()));
    }
}
