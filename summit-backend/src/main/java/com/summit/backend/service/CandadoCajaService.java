package com.summit.backend.service;

import com.summit.backend.model.CandadoCaja;
import com.summit.backend.repository.CandadoCajaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * El candado de la caja. Lo toman, dentro de su transacción, el cierre del turno, los cobros que se acreditan o se
 * anulan y los gastos: así pasan de a uno. La hora del movimiento se pide acá, después de tomar el candado:
 * un cobro que se confirma mientras otra persona cierra la caja espera, y queda con una hora posterior al cierre (entra
 * en el turno siguiente, no en ninguno). Tampoco pueden salir dos gastos en efectivo a la vez contra el mismo saldo.
 *
 * <p>Orden de los bloqueos, siempre el mismo para que no se traben entre sí: socio → pago → candado → membresía.</p>
 */
@Service
@RequiredArgsConstructor
public class CandadoCajaService {

    private final CandadoCajaRepository candados;

    /**
     * Toma el candado hasta que termine la transacción y devuelve la hora de este movimiento, con la precisión que
     * guarda la base (microsegundos).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LocalDateTime tomar() {
        if (candados.bloquear(CandadoCaja.UNICO).isEmpty()) {
            // La fila la deja la migración; esto es solo para una base armada a mano
            candados.saveAndFlush(new CandadoCaja(CandadoCaja.UNICO));
            candados.bloquear(CandadoCaja.UNICO);
        }
        return LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }
}
