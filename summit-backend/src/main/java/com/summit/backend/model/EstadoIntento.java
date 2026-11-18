package com.summit.backend.model;

/**
 * Estado de un intento de cobro con tarjeta (IntentoCobroTarjeta).
 */
public enum EstadoIntento {
    ABIERTO,     // se mandó (o se está por mandar) a Mercado Pago y todavía no quedó registrado como pago
    REGISTRADO,  // quedó registrado como pago
    RECHAZADO    // Mercado Pago rechazó la tarjeta: no hay nada que registrar
}
