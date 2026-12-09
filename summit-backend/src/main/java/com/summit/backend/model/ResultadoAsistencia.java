package com.summit.backend.model;

public enum ResultadoAsistencia {
    PERMITIDO,
    DENEGADO_CUENTA_INACTIVA,
    DENEGADO_MEMBRESIA_CONGELADA,
    DENEGADO_CUOTA_VENCIDA,
    DENEGADO_LIMITE_SEMANAL,
    DENEGADO_CERTIFICADO_MEDICO,
    // Recepción lo anuló (por ejemplo, la cámara reconoció mal a la persona): no cuenta como ingreso ni como día usado.
    // El resultado que tenía queda en LogAsistencia.resultadoAnulado
    ANULADO
}
