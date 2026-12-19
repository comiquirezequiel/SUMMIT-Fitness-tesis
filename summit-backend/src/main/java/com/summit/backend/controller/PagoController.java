package com.summit.backend.controller;

import com.summit.backend.dto.CajaResumenDTO;
import com.summit.backend.dto.CobroConTarjetaDTO;
import com.summit.backend.dto.CobroRequestDTO;
import com.summit.backend.dto.PagoListadoDTO;
import com.summit.backend.mercadopago.PasarelaTarjeta;
import com.summit.backend.model.EstadoPago;
import com.summit.backend.service.CobroConTarjetaService;
import com.summit.backend.service.PagoService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Controller de pagos y caja (cobros de recepción: en persona y con tarjeta por Mercado Pago).
 */
@RestController
@RequestMapping("/api/pagos")
@RequiredArgsConstructor
public class PagoController {

    private final PagoService pagoService;
    private final CobroConTarjetaService cobroConTarjetaService;
    private final PasarelaTarjeta pasarelaTarjeta;

    /**
     * Registra un cobro (ver CobroRequestDTO). El total lo calcula el backend; si no coincide con el que vio
     * recepción (totalMostrado), responde 409 sin registrar nada. "aVerificar": true deja una transferencia o un QR
     * pendiente hasta que el admin lo confirme. Quién cobró sale del token, nunca del body. El encabezado
     * Idempotency-Key (obligatorio) es la clave del intento: el mismo pedido repetido devuelve el pago ya registrado.
     */
    @PostMapping
    public ResponseEntity<?> registrar(@RequestBody CobroRequestDTO pedido,
                                       @RequestHeader(value = "Idempotency-Key", required = false) String clave,
                                       Authentication auth) {
        if (clave == null || clave.isBlank()) {
            throw new IllegalArgumentException("Falta la clave del intento de cobro: volvé a abrir el cobro");
        }
        PagoListadoDTO pago;
        try {
            pago = pagoService.registrarPago(pedido, clave.trim(), auth.getName());
        } catch (DataIntegrityViolationException e) {
            // El mismo pedido llegó dos veces a la vez y el otro lo guardó primero: es ese pago
            pago = pagoService.buscarPorClave(clave.trim(), pedido).orElseThrow(() -> e);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(pago);
    }

    /** Si al socio le corresponde matrícula, por qué y cuánto (alta con débito automático). */
    @GetMapping("/matricula/{idSocio}")
    public PagoService.MatriculaDTO matricula(@PathVariable Long idSocio) {
        return pagoService.consultarMatricula(idSocio);
    }

    /**
     * Cobra solo la matrícula (alta con débito automático: Mercado Pago cobra el primer mes sin ella). Mismo body que
     * el cobro (idUsuario, idPlan del débito, metodoPago, comprobante, totalMostrado = la matrícula que vio recepción)
     * y la misma clave del intento en Idempotency-Key. No extiende la membresía.
     */
    @PostMapping("/matricula")
    public ResponseEntity<?> registrarMatricula(@RequestBody CobroRequestDTO pedido,
                                                @RequestHeader(value = "Idempotency-Key", required = false) String clave,
                                                Authentication auth) {
        if (clave == null || clave.isBlank()) {
            throw new IllegalArgumentException("Falta la clave del intento de cobro: volvé a abrir el cobro");
        }
        PagoListadoDTO pago;
        try {
            pago = pagoService.registrarMatricula(pedido, clave.trim(), auth.getName());
        } catch (DataIntegrityViolationException e) {
            pago = pagoService.buscarPorClave(clave.trim(), pedido).orElseThrow(() -> e);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(pago);
    }

    /**
     * Cobro con tarjeta (ver CobroConTarjetaDTO): 201 con el pago (aprobado, o a verificar si Mercado Pago lo dejó en
     * proceso), 409 si cambió el total (no se llega a cobrar), 402 si Mercado Pago rechazó la tarjeta (no se registra
     * nada) y 503 si no se pudo hablar con Mercado Pago.
     */
    @PostMapping("/tarjeta")
    public ResponseEntity<?> cobrarConTarjeta(@RequestBody CobroConTarjetaDTO pedido, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(cobroConTarjetaService.cobrar(pedido, auth.getName()));
    }

    /** Para el formulario de tarjeta: el modo (SIMULADOR o MERCADO_PAGO) y la clave pública de Mercado Pago. */
    @GetMapping("/tarjeta/config")
    public Map<String, String> configTarjeta() {
        return Map.of("modo", pasarelaTarjeta.modo().name(), "publicKey", pasarelaTarjeta.publicKey());
    }

    /**
     * Detalle de un cobro antes de confirmarlo: precio del plan, descuento, matrícula y total. Mismo body que el
     * cobro; sin idUsuario es el de un socio nuevo.
     */
    @PostMapping("/presupuesto")
    public ResponseEntity<?> presupuesto(@RequestBody CobroRequestDTO pedido, Authentication auth) {
        return ResponseEntity.ok(pagoService.presupuesto(pedido, auth.getName()));
    }

    /**
     * Confirma o rechaza un pago "a verificar" (solo ADMIN: lo exige SecurityConfig).
     * Body: {"aprobado": true|false}
     */
    @PostMapping("/{idPago}/verificar")
    public ResponseEntity<?> verificar(@PathVariable Long idPago, @RequestBody Map<String, Object> request,
                                       Authentication auth) {
        Object aprobado = request.get("aprobado");
        if (!(aprobado instanceof Boolean decision)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Indicá si el pago se aprueba o se rechaza"));
        }
        return ResponseEntity.ok(pagoService.verificarPago(idPago, decision, auth.getName()));
    }

    /**
     * Anula un cobro aprobado cargado por error (solo ADMIN: lo exige SecurityConfig). Body: {"motivo": "..."}
     */
    @PostMapping("/{idPago}/anular")
    public ResponseEntity<?> anular(@PathVariable Long idPago, @RequestBody Map<String, String> request, Authentication auth) {
        return ResponseEntity.ok(pagoService.anularPago(idPago, request.get("motivo"), auth.getName()));
    }

    /**
     * Movimientos de caja paginados, del más reciente al más antiguo. ?estado=PENDIENTE filtra los "a verificar".
     */
    @GetMapping
    public ResponseEntity<Page<PagoListadoDTO>> listar(
            @RequestParam(required = false) EstadoPago estado,
            @PageableDefault(size = 20, sort = "fechaPago", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(pagoService.listar(estado, pageable));
    }

    @GetMapping("/resumen")
    public ResponseEntity<CajaResumenDTO> resumen() {
        return ResponseEntity.ok(pagoService.resumen());
    }

    @GetMapping("/socio/{idUsuario}")
    public ResponseEntity<?> historial(@PathVariable Long idUsuario) {
        return ResponseEntity.ok(pagoService.historialPorSocio(idUsuario));
    }
}
