package com.summit.backend.config;

import com.summit.backend.arca.ConfiguracionArca;
import com.summit.backend.mercadopago.PasarelaTarjeta;
import com.summit.backend.model.AmbienteArca;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Los simuladores (tarjeta y ARCA) registran cobros y facturas de mentira como si fueran de verdad: sirven para probar
 * y mostrar el sistema, no para un gimnasio funcionando. Si la instalación factura en PRODUCCION, el cobro con tarjeta
 * no puede estar en SIMULADOR: escribiendo "APRO" como titular quedaría un pago aprobado, con su membresía extendida y
 * su factura real, sin que haya entrado plata. En ese caso el backend no arranca.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GuardaSimuladores {

    private final ConfiguracionArca arca;
    private final PasarelaTarjeta tarjeta;

    @PostConstruct
    void controlar() {
        boolean facturaDeVerdad = arca.habilitada() && arca.ambiente() == AmbienteArca.PRODUCCION;
        boolean tarjetaSimulada = tarjeta.modo() == PasarelaTarjeta.Modo.SIMULADOR;
        if (facturaDeVerdad && tarjetaSimulada) {
            throw new IllegalStateException("La facturación está en PRODUCCION y el cobro con tarjeta en SIMULADOR "
                    + "(MP_TARJETA): el simulador aprueba cobros sin plata. Poné MP_TARJETA en MERCADO_PAGO o en APAGADO");
        }
        if (tarjetaSimulada) {
            log.warn("El cobro con tarjeta está en SIMULADOR: aprueba cobros de mentira. No usar en un gimnasio funcionando");
        }
        if (arca.habilitada() && arca.ambiente() == AmbienteArca.SIMULADOR && tarjeta.modo() == PasarelaTarjeta.Modo.MERCADO_PAGO) {
            log.warn("Se cobra con tarjeta de verdad y la factura electrónica está en SIMULADOR: las facturas no son válidas");
        }
    }
}
