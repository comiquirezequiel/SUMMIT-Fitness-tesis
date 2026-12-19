package com.summit.backend.controller;

import com.summit.backend.arca.ConfiguracionArca;
import com.summit.backend.dto.AuthResponse;
import com.summit.backend.dto.LoginRequest;
import com.summit.backend.mercadopago.PasarelaTarjeta;
import com.summit.backend.service.MercadoPagoClient;
import com.summit.backend.service.AuthService;
import com.summit.backend.service.PasswordService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.Map;

/**
 * Controller de autenticación del personal: login y contraseñas. Todo público (sin token), salvo cambiar la
 * propia contraseña.
 * No hay registro público: las cuentas del personal las crea un ADMIN (POST /api/usuarios).
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final PasswordService passwordService;
    private final ConfiguracionArca configuracionArca;
    private final PasarelaTarjeta pasarelaTarjeta;
    private final MercadoPagoClient mercadoPago;

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request, jakarta.servlet.http.HttpServletRequest http) {
        // La IP real: detrás de Caddy, Tomcat la toma del encabezado solo si viene del proxy local (forward-headers-strategy)
        return authService.login(request, http.getRemoteAddr());
    }

    /**
     * Cambia la propia contraseña pidiendo la actual (desde el panel o la pantalla de la contraseña temporal).
     * Pide token (SecurityConfig). Responde como el login, con un token nuevo: los anteriores dejan de servir.
     */
    @PutMapping("/password")
    public AuthResponse cambiarPassword(@RequestBody Map<String, String> datos, Authentication auth) {
        return authService.cambiarPassword(auth.getName(), datos.get("actual"), datos.get("nueva"));
    }

    /** Cierra la sesión: el token con el que se llama (y los anteriores de esa cuenta) deja de servir. */
    @PostMapping("/logout")
    public Map<String, String> logout(Authentication auth) {
        if (auth != null) {
            authService.cerrarSesion(auth.getName());
        }
        return Map.of("mensaje", "Sesión cerrada");
    }

    /**
     * Qué funciones opcionales están activas, para que el frontend muestre solo esas: "¿Olvidaste tu contraseña?"
     * por email (hace falta un correo saliente configurado), la factura electrónica de ARCA (summit.arca.habilitada)
     * el cobro con tarjeta por Mercado Pago (summit.pagos.tarjeta.modo) y el débito automático (MP_ACCESS_TOKEN).
     */
    @GetMapping("/funciones")
    public Map<String, Boolean> funciones() {
        return Map.of("recuperacionPorEmail", passwordService.recuperacionDisponible(),
                "facturacion", configuracionArca.habilitada(), "cobroConTarjeta", pasarelaTarjeta.habilitada(),
                "debitoAutomatico", mercadoPago.habilitado());
    }

    /**
     * "¿Olvidaste tu contraseña?": manda un link para elegir una nueva, si el email es de una cuenta activa.
     * Responde siempre lo mismo, para no revelar qué emails están registrados.
     */
    @PostMapping("/olvide-password")
    public Map<String, String> olvidePassword(@RequestBody Map<String, String> datos) {
        passwordService.solicitarRecuperacion(datos.get("email"));
        return Map.of("mensaje",
                "Si el email es de una cuenta del gimnasio, te llega un link para elegir una contraseña nueva. Mirá también en spam.");
    }

    /** Elige una contraseña nueva con el link del mail. Devuelve el email, para entrar. */
    @PostMapping("/restablecer-password")
    public Map<String, String> restablecerPassword(@RequestBody Map<String, String> datos) {
        return Map.of("email", passwordService.restablecerConToken(datos.get("token"), datos.get("password")));
    }
}
