package com.summit.backend.dto;

import com.summit.backend.model.CertificadoMedico;
import lombok.Builder;

/**
 * Un certificado médico que espera la revisión de un profesor, con el socio al que pertenece ("Aptos a revisar").
 */
@Builder
public record AptoPendienteDTO(
        Long idSocio,
        String nombreSocio,
        String dni,
        Long fotoVersion, // null si no tiene foto
        CertificadoMedico certificado) {
}
