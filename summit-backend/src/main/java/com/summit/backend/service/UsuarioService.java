package com.summit.backend.service;

import com.summit.backend.dto.StaffRequestDTO;
import com.summit.backend.dto.UsuarioUpdateDTO;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.NoSuchElementException;

/**
 * Servicio de gestión de usuarios/socios.
 * CRUD paginado con soft delete (baja lógica).
 */
@Service
@RequiredArgsConstructor
public class UsuarioService {

    private final UsuarioRepository usuarioRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordService passwordService;
    private final com.summit.backend.service.facial.ReconocimientoFacialService reconocimientoFacialService;

    /**
     * Alta de personal (ADMIN, RECEPCION o PROFESOR).
     * Los socios se crean desde SocioService (el alta la hace recepción).
     */
    public Usuario crearStaff(StaffRequestDTO request) {
        Rol rol;
        try {
            rol = Rol.valueOf(request.rol().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Rol inválido: " + request.rol());
        }
        if (rol == Rol.SOCIO) {
            throw new IllegalArgumentException("Los socios se dan de alta desde /api/socios");
        }
        // La misma regla que para cualquier contraseña (8 caracteres, con letras y números), aunque sea temporal
        PasswordService.validarNueva(request.password());
        if (usuarioRepository.existsByEmail(request.email())) {
            throw new IllegalArgumentException("El email ya se encuentra registrado");
        }
        if (usuarioRepository.existsByDni(request.dni())) {
            throw new IllegalArgumentException("El DNI ya se encuentra registrado");
        }

        Usuario usuario = Usuario.builder()
                .dni(request.dni())
                .nombreCompleto(request.nombreCompleto())
                .email(request.email())
                .password(passwordEncoder.encode(request.password()))
                .telefono(request.telefono())
                .rol(rol)
                .estado(EstadoUsuario.ACTIVO)
                // La contraseña inicial la eligió el admin: al entrar por primera vez tiene que cambiarla
                .debeCambiarPassword(true)
                .build();
        return usuarioRepository.save(usuario);
    }

    /**
     * Restablece la contraseña de otro usuario con una temporal, que el admin le da en persona y hay que
     * cambiar al entrar. La propia se cambia con PUT /api/auth/password.
     *
     * @param emailAdmin quien lo pide
     * @return la contraseña temporal (no se guarda en ningún lado salvo su hash)
     */
    public String restablecerPassword(Long id, String emailAdmin) {
        Usuario usuario = buscarPorId(id);
        if (emailAdmin.equalsIgnoreCase(usuario.getEmail())) {
            throw new IllegalArgumentException("Tu propia contraseña la cambiás desde tu perfil, con la actual");
        }
        return passwordService.restablecerConTemporal(usuario);
    }

    /**
     * Lista todos los usuarios con paginación defensiva.
     */
    public Page<Usuario> listarTodos(Pageable pageable) {
        return usuarioRepository.findAll(pageable);
    }

    /**
     * Lista usuarios filtrados por rol con paginación.
     */
    public java.util.List<Usuario> listarPorRol(Rol rol) {
        return usuarioRepository.findByRol(rol);
    }

    public Usuario buscarPorId(Long id) {
        return usuarioRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("No encontramos a esa persona: puede que la hayan dado de baja. Actualizá la pantalla"));
    }

    public Usuario buscarPorDni(String dni) {
        return usuarioRepository.findByDni(dni)
                .orElseThrow(() -> new NoSuchElementException("No hay nadie registrado con el DNI " + dni));
    }

    /**
     * Actualiza los datos de un usuario existente.
     */
    @Transactional
    public Usuario actualizar(Long id, UsuarioUpdateDTO datos) {
        Usuario usuario = buscarPorId(id);
        if (datos.nombreCompleto() != null) {
            usuario.setNombreCompleto(datos.nombreCompleto().trim());
        }
        if (datos.telefono() != null) {
            usuario.setTelefono(datos.telefono().isBlank() ? null : datos.telefono().trim());
        }
        if (datos.email() != null) {
            String email = datos.email().trim();
            if (email.isEmpty()) {
                throw new IllegalArgumentException("El email es obligatorio");
            }
            if (!email.equalsIgnoreCase(usuario.getEmail()) && usuarioRepository.existsByEmail(email)) {
                throw new IllegalArgumentException("El email ya se encuentra registrado");
            }
            usuario.setEmail(email);
        }
        return usuarioRepository.save(usuario);
    }

    /**
     * Baja lógica del personal: cambia el estado a INACTIVO sin borrar el registro. No se puede con la propia cuenta
     * ni con el único administrador activo (nadie podría volver a entrar a gestionar el sistema). Si es un profesor con
     * ingreso facial, se borran sus datos faciales. Los socios se dan de baja desde su ficha (SocioService), que además
     * corta su débito automático.
     *
     * @param emailQuien quien lo pide
     */
    @Transactional
    public void desactivar(Long id, String emailQuien) {
        Usuario usuario = buscarPorId(id);
        if (usuario.getRol() == Rol.SOCIO) {
            throw new IllegalArgumentException("Los socios se dan de baja desde su ficha");
        }
        if (emailQuien.equalsIgnoreCase(usuario.getEmail())) {
            throw new IllegalStateException("No podés desactivar tu propia cuenta: pedíselo a otro administrador");
        }
        if (usuario.getRol() == Rol.ADMIN && usuario.getEstado() == EstadoUsuario.ACTIVO
                && usuarioRepository.countByRolAndEstado(Rol.ADMIN, EstadoUsuario.ACTIVO) <= 1) {
            throw new IllegalStateException("Es el único administrador activo: no se puede desactivar");
        }
        usuario.setEstado(EstadoUsuario.INACTIVO);
        usuarioRepository.save(usuario);
        // Dato biométrico (Ley 25.326): ya no hace falta
        reconocimientoFacialService.borrarDatosFaciales(id, emailQuien);
    }

    /**
     * Reactiva un usuario previamente dado de baja.
     */
    public void activar(Long id) {
        Usuario usuario = buscarPorId(id);
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuarioRepository.save(usuario);
    }
}
