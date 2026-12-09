package com.summit.backend.service;

import com.summit.backend.dto.AuthResponse;
import com.summit.backend.dto.LoginRequest;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.UsuarioRepository;
import com.summit.backend.security.IntentosDeLogin;
import com.summit.backend.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Servicio de autenticación del personal.
 * Gestiona el login con contraseñas encriptadas con BCrypt y la generación del JWT (dura jwt.expiration).
 * Los socios no entran al sistema: son fichas que maneja el personal.
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UsuarioRepository usuarioRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final PasswordService passwordService;
    private final IntentosDeLogin intentosDeLogin;

    // Un hash cualquiera, para comparar cuando la cuenta no existe (se arma una vez, con el mismo costo que los reales)
    private volatile String hashDeRelleno;

    private String hashDeRelleno() {
        if (hashDeRelleno == null) {
            hashDeRelleno = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
        }
        return hashDeRelleno;
    }

    /**
     * Autentica a un usuario del personal por email y contraseña.
     * @throws BadCredentialsException si las credenciales son inválidas, la cuenta no está activa o es de un socio
     */
    public AuthResponse login(LoginRequest request) {
        return login(request, "");
    }

    /**
     * Como {@link #login(LoginRequest)}, sabiendo desde qué PC (IP) se intenta: el bloqueo por contraseñas
     * equivocadas es por cuenta y lugar (ver IntentosDeLogin).
     */
    public AuthResponse login(LoginRequest request, String ip) {
        long espera = intentosDeLogin.minutosDeEspera(request.email(), ip);
        if (espera > 0) {
            throw new BadCredentialsException("Demasiados intentos fallidos con esta cuenta: probá de nuevo en "
                    + espera + (espera == 1 ? " minuto" : " minutos"));
        }

        Usuario usuario = usuarioRepository.findByEmail(request.email())
                .filter(u -> u.getRol() != Rol.SOCIO && u.getPassword() != null)
                .orElse(null);
        // Se calcula BCrypt exista o no la cuenta: si no, el tiempo de respuesta dice qué emails están registrados
        boolean coincide = passwordEncoder.matches(request.password(),
                usuario != null ? usuario.getPassword() : hashDeRelleno());
        if (usuario == null || !coincide) {
            intentosDeLogin.anotarFallo(request.email(), ip);
            throw new BadCredentialsException("Credenciales inválidas");
        }
        intentosDeLogin.anotarExito(request.email(), ip);

        if (usuario.getEstado() != EstadoUsuario.ACTIVO) {
            throw new BadCredentialsException("La cuenta está " + textoEstado(usuario.getEstado()) + ": comunicate con el administrador");
        }

        return respuesta(usuario);
    }

    /**
     * Cambia la propia contraseña (pidiendo la actual) y da un token nuevo: los anteriores dejan de servir.
     * @throws IllegalArgumentException si la actual no coincide o la nueva no sirve
     */
    public AuthResponse cambiarPassword(String email, String actual, String nueva) {
        return respuesta(passwordService.cambiar(email, actual, nueva));
    }

    /**
     * Cierra la sesión de verdad: los tokens emitidos hasta ahora dejan de servir (también en otros dispositivos de esa
     * misma cuenta), no solo se borran del navegador. Un token robado no sobrevive al cierre de sesión.
     */
    @org.springframework.transaction.annotation.Transactional
    public void cerrarSesion(String email) {
        usuarioRepository.findByEmail(email).ifPresent(usuario -> {
            // En segundos, que es lo que guarda el token; un segundo después para que el token de ahora tampoco sirva
            usuario.setSesionesDesde(java.time.LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusSeconds(1));
            usuarioRepository.save(usuario);
        });
    }

    private AuthResponse respuesta(Usuario usuario) {
        return AuthResponse.builder()
                .token(jwtTokenProvider.generateToken(usuario.getEmail(), usuario.getRol().name()))
                .idUsuario(usuario.getIdUsuario())
                .email(usuario.getEmail())
                .nombreCompleto(usuario.getNombreCompleto())
                .rol(usuario.getRol().name())
                .debeCambiarPassword(usuario.isDebeCambiarPassword())
                .build();
    }

    // "cuenta" es femenino: el nombre del enum (INACTIVO, CANCELADO...) no sirve tal cual
    private static String textoEstado(EstadoUsuario estado) {
        return switch (estado) {
            case INACTIVO -> "inactiva";
            case PENDIENTE -> "pendiente de activación";
            case CANCELADO -> "dada de baja";
            default -> estado.name().toLowerCase();
        };
    }
}
