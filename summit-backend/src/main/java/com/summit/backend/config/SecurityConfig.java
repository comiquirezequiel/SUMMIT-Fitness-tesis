package com.summit.backend.config;

import com.summit.backend.security.DispositivoFacialFilter;
import com.summit.backend.security.JwtAuthenticationFilter;
import com.summit.backend.service.facial.ConfiguracionFacial;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Configuración central de Spring Security.
 * Define endpoints públicos/privados, CORS, sesión stateless y filtro JWT. El login lo resuelve AuthService
 * (contraseña con BCrypt) y cada pedido se autentica con su token en JwtAuthenticationFilter.
 */
@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final RateLimitingFilter rateLimitingFilter;
    private final ConfiguracionFacial configuracionFacial;

    // Origenes del frontend que pueden llamar a la API (summit.cors.origins, separados por coma)
    @Value("${summit.cors.origins}")
    private List<String> origenesPermitidos;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            // El límite de pedidos corre antes de autenticar (no gasta una consulta en quien ya se pasó)
            .addFilterBefore(rateLimitingFilter, JwtAuthenticationFilter.class)
            // El servicio de la cámara (summit-facial) se identifica con su propio token, después del límite de pedidos
            .addFilterAfter(new DispositivoFacialFilter(configuracionFacial), RateLimitingFilter.class)
            // Sin token o con token vencido: 401 (el 403 queda para "logueado pero sin permiso")
            .exceptionHandling(ex -> ex.authenticationEntryPoint(
                    new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .authorizeHttpRequests(auth -> auth
                // Cambiar la propia contraseña: con token (también con una contraseña temporal)
                .requestMatchers(HttpMethod.PUT, "/api/auth/password").authenticated()
                // Endpoints públicos (sin token)
                .requestMatchers("/api/auth/**").permitAll()
                // Página de error interna de Spring: si queda protegida, un 403 se convierte en 401
                .requestMatchers("/error").permitAll()

                // Usuarios del sistema: RECEPCION consulta; alta, edición y baja del personal solo ADMIN
                .requestMatchers(HttpMethod.GET, "/api/usuarios/**").hasAnyRole("ADMIN", "RECEPCION")
                .requestMatchers("/api/usuarios/**").hasRole("ADMIN")

                // Socios y certificados: el PROFESOR consulta (lo necesita el constructor de rutinas) y, además, revisa
                // los aptos médicos: aprueba o rechaza un certificado y corrige sus patologías (los dos PATCH). Cargar
                // un certificado y todo lo demás del socio sigue siendo de ADMIN y RECEPCION
                // Importar socios desde una planilla: solo el admin
                .requestMatchers(HttpMethod.POST, "/api/socios/importar").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/socios/**").hasAnyRole("ADMIN", "RECEPCION", "PROFESOR")
                .requestMatchers(HttpMethod.PATCH, "/api/socios/*/certificados/*", "/api/socios/*/certificados/*/estado")
                    .hasAnyRole("ADMIN", "RECEPCION", "PROFESOR")
                .requestMatchers("/api/socios/**").hasAnyRole("ADMIN", "RECEPCION")
                // Aptos a revisar (los certificados pendientes): los tres roles
                .requestMatchers(HttpMethod.GET, "/api/certificados/pendientes/**").hasAnyRole("ADMIN", "RECEPCION", "PROFESOR")

                // Datos del gimnasio: también los lee el PROFESOR (van en el encabezado del PDF de las rutinas)
                .requestMatchers(HttpMethod.GET, "/api/configuracion/gimnasio/**").hasAnyRole("ADMIN", "RECEPCION", "PROFESOR")
                // Reglas de acceso del gimnasio: RECEPCION consulta, solo ADMIN modifica
                .requestMatchers(HttpMethod.GET, "/api/configuracion/**").hasAnyRole("ADMIN", "RECEPCION")
                .requestMatchers("/api/configuracion/**").hasRole("ADMIN")

                // Gestión de planes: solo ADMIN
                .requestMatchers(HttpMethod.POST, "/api/planes/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/planes/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/planes/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/planes/**").authenticated()

                // Suscripciones (solo consulta: se extienden únicamente con un cobro) y pagos: ADMIN y RECEPCION
                .requestMatchers(HttpMethod.GET, "/api/suscripciones/**").hasAnyRole("ADMIN", "RECEPCION")
                .requestMatchers("/api/suscripciones/**").denyAll()
                // Un pago "a verificar" lo confirma o rechaza solo el ADMIN (no quien lo cobró)
                .requestMatchers(HttpMethod.POST, "/api/pagos/*/verificar", "/api/pagos/*/anular").hasRole("ADMIN")
                .requestMatchers("/api/pagos/**").hasAnyRole("ADMIN", "RECEPCION")
                // Caja de recepción: gastos, turno y cierre (arqueo)
                .requestMatchers("/api/caja/**").hasAnyRole("ADMIN", "RECEPCION")
                // Seguimiento de socios: inactividad y tareas de contacto
                .requestMatchers("/api/seguimiento/**").hasAnyRole("ADMIN", "RECEPCION")
                // Factura electrónica: recepción ve los comprobantes y puede mandar ya lo pendiente; el resto, el ADMIN
                .requestMatchers(HttpMethod.GET, "/api/facturacion/**").hasAnyRole("ADMIN", "RECEPCION")
                .requestMatchers(HttpMethod.POST, "/api/facturacion/procesar").hasAnyRole("ADMIN", "RECEPCION")
                .requestMatchers("/api/facturacion/**").hasRole("ADMIN")
                // Débito automático desde recepción
                .requestMatchers("/api/debitos/**").hasAnyRole("ADMIN", "RECEPCION")

                // Ingreso facial: el servicio de la cámara (rol DISPOSITIVO_FACIAL, ver DispositivoFacialFilter) carga
                // los vectores y avisa los ingresos; recepción ve lo que reconoce y hace el alta o borra los datos faciales
                // de un socio (los de un profesor, solo el ADMIN: lo controla ReconocimientoFacialService)
                .requestMatchers(DispositivoFacialFilter.RUTAS + "**").hasRole(DispositivoFacialFilter.ROL)
                .requestMatchers("/api/facial/**").hasAnyRole("ADMIN", "RECEPCION")

                // Asistencia del personal (horas trabajadas y correcciones): solo ADMIN
                .requestMatchers("/api/asistencia/personal/**").hasRole("ADMIN")
                // Asistencia / Check-in y tablero de recepción: ADMIN y RECEPCION
                .requestMatchers("/api/asistencia/**").hasAnyRole("ADMIN", "RECEPCION")

                // Asistente de IA (lee certificados y sugiere ejercicios): solo el personal
                // (un socio recibe 403: maneja datos de salud de otros socios y consume la GPU del gimnasio)
                .requestMatchers("/api/ia/**").hasAnyRole("ADMIN", "RECEPCION", "PROFESOR")
                .requestMatchers("/api/dashboard/**").hasAnyRole("ADMIN", "RECEPCION")
                // Métricas: la asistencia la ven ADMIN y RECEPCION; los ingresos, solo ADMIN
                .requestMatchers("/api/metricas/ingresos", "/api/metricas/descuentos").hasRole("ADMIN")
                .requestMatchers("/api/metricas/**").hasAnyRole("ADMIN", "RECEPCION")

                // Rutinas: las arman ADMIN y PROFESOR. El cruce con las patologías del socio es dato de salud.
                // Consulta: cualquier usuario del personal
                .requestMatchers(HttpMethod.GET, "/api/rutinas/validar-ejercicio").hasAnyRole("ADMIN", "PROFESOR")
                .requestMatchers(HttpMethod.GET, "/api/rutinas/socio/*/ejercicios-a-evitar").hasAnyRole("ADMIN", "PROFESOR")
                .requestMatchers(HttpMethod.GET, "/api/rutinas/**").authenticated()
                .requestMatchers("/api/rutinas/**").hasAnyRole("ADMIN", "PROFESOR")

                // Catálogo de ejercicios: lo mantienen ADMIN y PROFESOR; los GIFs/imágenes se sirven para <img>
                .requestMatchers(HttpMethod.GET, "/api/ejercicios/media/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/ejercicios/**").hasAnyRole("ADMIN", "PROFESOR")
                .requestMatchers(HttpMethod.PUT, "/api/ejercicios/**").hasAnyRole("ADMIN", "PROFESOR")
                .requestMatchers(HttpMethod.DELETE, "/api/ejercicios/**").hasAnyRole("ADMIN", "PROFESOR")

                // Clases: solo ADMIN las crea, edita o desactiva
                .requestMatchers(HttpMethod.POST, "/api/clases/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/clases/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/clases/**").hasRole("ADMIN")

                // Asistencia a clases (presente/ausente) y lista de inscriptos con DNI: personal del gimnasio
                .requestMatchers(HttpMethod.PATCH, "/api/reservas/**").hasAnyRole("ADMIN", "RECEPCION", "PROFESOR")
                .requestMatchers(HttpMethod.GET, "/api/reservas/horario/**").hasAnyRole("ADMIN", "RECEPCION", "PROFESOR")

                // Lectura de ejercicios y clases, y reservas: cualquier usuario del personal
                .requestMatchers("/api/ejercicios/**", "/api/clases/**", "/api/reservas/**").authenticated()

                // Todo lo demás requiere autenticación
                .anyRequest().authenticated()
            );

        return http.build();
    }

    // El limitador y el filtro del token solo corren dentro de la cadena de seguridad: sin esto, Spring Boot los
    // registraría además como filtros sueltos y cada pedido pasaría (y contaría) dos veces
    @Bean
    public FilterRegistrationBean<RateLimitingFilter> limitadorSoloEnLaCadena(RateLimitingFilter filtro) {
        FilterRegistrationBean<RateLimitingFilter> registro = new FilterRegistrationBean<>(filtro);
        registro.setEnabled(false);
        return registro;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origenesPermitidos);
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        // Encabezados propios que el panel lee (por ejemplo, el aviso al guardar un plan)
        configuration.setExposedHeaders(List.of("X-Aviso", "Retry-After"));
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}
