package com.summit.backend.security;

import com.summit.backend.service.facial.ConfiguracionFacial;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Identifica al servicio de la cámara (summit-facial) en /api/facial/dispositivo/**: manda FACIAL_TOKEN en el
 * encabezado X-Summit-Dispositivo y queda autenticado con el rol DISPOSITIVO_FACIAL, que solo sirve para esas rutas.
 * No es un usuario: no tiene contraseña, no entra al panel y no ve nada más.
 *
 * <p>Además del token, solo se aceptan pedidos de esta misma PC: el servicio de la cámara corre al lado del backend y le
 * habla por 127.0.0.1. Desde otra PC (aunque alguien haya copiado el token de config.local.json) estas rutas devuelven
 * 403: por acá se bajan los vectores faciales de todos y se registran ingresos, también los de los profesores. Detrás de
 * Caddy, la IP es la del cliente real (forward-headers-strategy), así que un pedido que llega por la red no pasa como
 * local; Caddy además las bloquea (Caddyfile).</p>
 *
 * <p>No es un @Component a propósito: lo arma SecurityConfig, así corre solo dentro de la cadena de seguridad.</p>
 */
public class DispositivoFacialFilter extends OncePerRequestFilter {

    public static final String ENCABEZADO = "X-Summit-Dispositivo";
    public static final String RUTAS = "/api/facial/dispositivo/";
    public static final String ROL = "DISPOSITIVO_FACIAL";

    private final ConfiguracionFacial configuracion;

    public DispositivoFacialFilter(ConfiguracionFacial configuracion) {
        this.configuracion = configuracion;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(RUTAS);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!configuracion.habilitado()) {
            responder(response, HttpStatus.SERVICE_UNAVAILABLE, "El reconocimiento facial está apagado: faltan "
                    + "FACIAL_TOKEN y FACIAL_CLAVE en application-local.properties");
            return;
        }
        if (!desdeEstaPc(request)) {
            responder(response, HttpStatus.FORBIDDEN, "El servicio de la cámara solo se puede conectar desde la PC del backend");
            return;
        }
        if (!configuracion.tokenValido(request.getHeader(ENCABEZADO))) {
            responder(response, HttpStatus.UNAUTHORIZED, "El servicio de la cámara no se identificó: revisá que "
                    + "summit_token (summit-facial) sea igual a FACIAL_TOKEN (backend)");
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "camara", null, List.of(new SimpleGrantedAuthority("ROLE_" + ROL))));
        chain.doFilter(request, response);
    }

    // La IP llega como texto (no se resuelve ningún nombre): 127.0.0.1, ::1 o 0:0:0:0:0:0:0:1
    static boolean desdeEstaPc(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        if (ip == null || ip.isBlank()) {
            return false; // getByName(null) devolvería la dirección local
        }
        try {
            return java.net.InetAddress.getByName(ip).isLoopbackAddress();
        } catch (java.net.UnknownHostException | RuntimeException e) {
            return false;
        }
    }

    private static void responder(HttpServletResponse response, HttpStatus estado, String mensaje) throws IOException {
        response.setStatus(estado.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"" + mensaje.replace("\"", "'") + "\"}");
    }
}
