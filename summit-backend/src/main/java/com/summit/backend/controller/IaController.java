package com.summit.backend.controller;

import com.summit.backend.service.AsistenteIaService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * Asistente de IA local (Ollama) para el personal: lee certificados médicos (los ejercicios a evitar los calcula
 * RutinaService con la regla firme, sin IA).
 * Todo es una propuesta: nada se guarda hasta que el personal lo confirma en la ficha del socio.
 * Si Ollama no está corriendo responde 503 y el resto del sistema sigue funcionando.
 *
 * <p><b>Rol en la arquitectura:</b> es la "puerta de entrada" HTTP (capa Controller). Recibe los pedidos del
 * frontend y delega todo el trabajo en {@link AsistenteIaService}. Los errores los traduce GlobalExceptionHandler
 * (503 si la IA no está, 404 si el socio o el certificado no existen, 400 si los datos no sirven).</p>
 *
 * <p><b>Seguridad:</b> SecurityConfig restringe /api/ia/** a ADMIN, RECEPCION y PROFESOR: un socio recibe 403.
 * Además el pedido debe traer un token JWT válido (si no, 401).</p>
 */
// @RestController: las respuestas de los métodos se convierten automáticamente a JSON.
@RestController
// Todas las rutas de esta clase empiezan con /api/ia
@RequestMapping("/api/ia")
@RequiredArgsConstructor
public class IaController {

    private final AsistenteIaService asistente;

    /**
     * GET /api/ia/estado → {"disponible": true, "modelo": "qwen3-vl:2b-instruct", "motivo": null, "ocr": true,
     * "modeloTexto": "qwen2.5:1.5b", "textoDisponible": true}
     * La página lo consulta para habilitar o deshabilitar los botones de IA y explicar por qué. Leer un
     * certificado necesita el OCR o la IA; sugerir ejercicios necesita la IA.
     */
    @GetMapping("/estado")
    public ResponseEntity<AsistenteIaService.EstadoIa> estado() {
        return ResponseEntity.ok(asistente.estado());
    }

    /**
     * GET /api/ia/lecturas/{idLectura}: cómo sigue la lectura de un certificado. Los dos POST de abajo responden
     * enseguida (con los datos críticos, o "LEYENDO") y la lectura se completa en segundo plano; la página la
     * vuelve a pedir hasta que el estado es COMPLETA o ERROR. 404 si ya venció (30 minutos).
     */
    @GetMapping("/lecturas/{idLectura}")
    public ResponseEntity<?> lectura(@PathVariable String idLectura) {
        return ResponseEntity.ok(asistente.lectura(idLectura));
    }

    /**
     * DELETE /api/ia/lecturas/{idLectura}: cancela una lectura en curso para interrumpir el hilo que espera a Ollama
     * y descargar el modelo de la RAM si no hay otras lecturas pendientes.
     */
    @DeleteMapping("/lecturas/{idLectura}")
    public ResponseEntity<Void> cancelarLectura(@PathVariable String idLectura) {
        asistente.cancelarLectura(idLectura);
        return ResponseEntity.noContent().build();
    }

    /**
     * Lee un certificado ANTES de subirlo (alta de socio o carga nueva) para precargar el formulario.
     *
     * <p>POST /api/ia/certificados/analizar con formato multipart/form-data (el formato de los formularios con
     * archivos): campo "archivo" (el PDF o la imagen) y "dni" opcional (DNI del socio, para detectar si el
     * certificado es de otra persona). Se declaran required=false para validar en el servicio y responder
     * un mensaje en español en lugar del error genérico de Spring.</p>
     */
    @PostMapping(value = "/certificados/analizar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> analizarArchivo(@RequestParam(value = "archivo", required = false) MultipartFile archivo,
                                             @RequestParam(value = "dni", required = false) String dni) {
        return ResponseEntity.ok(asistente.analizarArchivo(archivo, dni));
    }

    /**
     * Lee un certificado que ya está en la ficha del socio.
     * POST /api/ia/socios/{idSocio}/certificados/{idCertificado}/analizar
     * (POST y no GET porque es una operación costosa que no debe dispararse sola, por ejemplo por un precargado del navegador).
     */
    @PostMapping("/socios/{idSocio}/certificados/{idCertificado}/analizar")
    public ResponseEntity<?> analizarGuardado(@PathVariable Long idSocio, @PathVariable Long idCertificado) {
        return ResponseEntity.ok(asistente.analizarGuardado(idSocio, idCertificado));
    }
}
