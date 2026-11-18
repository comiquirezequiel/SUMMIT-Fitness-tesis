package com.summit.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/**
 * Lo que se puede corregir de alguien del personal (PUT /api/usuarios/{id}): solo estos tres datos. El rol, el
 * estado y la contraseña tienen sus propias operaciones. Un dato que no viene (null) queda como estaba.
 */
public record UsuarioUpdateDTO(
        @Size(min = 3, max = 100, message = "El nombre debe tener entre 3 y 100 caracteres")
        String nombreCompleto,

        @Email(message = "Formato de email inválido")
        @Size(max = 100, message = "El email no puede exceder 100 caracteres")
        String email,

        @Size(max = 25, message = "El teléfono no puede exceder 25 caracteres")
        String telefono
) {
}
