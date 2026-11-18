package com.summit.backend.service;

import com.summit.backend.dto.CobroRequestDTO;
import com.summit.backend.dto.PresupuestoDTO;
import com.summit.backend.mercadopago.PasarelaTarjeta;
import com.summit.backend.model.EstadoIntento;
import com.summit.backend.model.IntentoCobroTarjeta;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.IntentoCobroTarjetaRepository;
import com.summit.backend.repository.PagoHistorialRepository;
import com.summit.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Constancia de los cobros con tarjeta (IntentoCobroTarjeta). Cada paso es una transacción corta y propia, separada de
 * la que registra el pago: si esa falla, el intento queda guardado igual, con lo que respondió Mercado Pago.
 */
@Service
@RequiredArgsConstructor
public class IntentosCobroService {

    // Cuánto se espera a que termine otro cobro con tarjeta del mismo socio antes de dejar empezar uno nuevo
    static final int MINUTOS_OTRO_INTENTO = 2;

    private final IntentoCobroTarjetaRepository intentos;
    private final UsuarioRepository usuarioRepository;
    private final PagoHistorialRepository pagoHistorialRepository;
    private final ObjectMapper mapper;

    @Transactional(readOnly = true)
    public Optional<IntentoCobroTarjeta> buscar(String clave) {
        return intentos.findByClave(clave);
    }

    /**
     * Deja constancia del cobro antes de mandarlo a Mercado Pago. Si el intento ya existía (un reintento) y Mercado Pago
     * todavía no había respondido, se actualiza con el cobro de ahora.
     */
    @Transactional
    public IntentoCobroTarjeta abrir(String clave, CobroRequestDTO pedido, PresupuestoDTO detalle, String emailRegistrador) {
        // El socio bloqueado: el mismo pedido dos veces a la vez pasa de a uno, y el segundo encuentra este intento
        Usuario socio = usuarioRepository.findParaActualizar(pedido.idUsuario())
                .orElseThrow(() -> new NoSuchElementException("Usuario no encontrado"));
        // Con el socio bloqueado, de dos puestos que le cobran a la vez con tarjetas distintas el segundo ve el intento
        // del primero (el control de "cobro repetido" no alcanza: el primero todavía no quedó registrado como pago)
        if (intentos.existsByUsuarioIdUsuarioAndEstadoAndClaveNotAndCreadoAfter(socio.getIdUsuario(), EstadoIntento.ABIERTO,
                clave, LocalDateTime.now().minusMinutes(MINUTOS_OTRO_INTENTO))) {
            throw new IllegalStateException("A este socio se le está cobrando con tarjeta desde otro puesto: esperá un "
                    + "momento y fijate en sus cobros antes de volver a intentar");
        }
        IntentoCobroTarjeta intento = intentos.findByClave(clave).orElseGet(() -> IntentoCobroTarjeta.builder()
                .clave(clave)
                .usuario(socio)
                .estado(EstadoIntento.ABIERTO)
                .build());
        if (intento.getMpPaymentId() == null) {
            intento.setMonto(detalle.total());
            intento.setPedido(mapper.writeValueAsString(pedido));
            intento.setDetalle(mapper.writeValueAsString(detalle));
            intento.setRegistradoPorEmail(emailRegistrador);
        }
        return intentos.save(intento);
    }

    /** Lo que respondió Mercado Pago. Un rechazo cierra el intento: no hay nada que registrar. */
    @Transactional
    public void anotarResultado(Long idIntento, PasarelaTarjeta.Resultado resultado) {
        IntentoCobroTarjeta intento = intentos.findById(idIntento).orElseThrow();
        intento.setMpPaymentId(resultado.id());
        intento.setMpEstado(resultado.estado());
        if (resultado.rechazado()) {
            intento.setEstado(EstadoIntento.RECHAZADO);
        }
    }

    @Transactional
    public void cerrar(Long idIntento, Long idPago) {
        IntentoCobroTarjeta intento = intentos.findById(idIntento).orElseThrow();
        intento.setEstado(EstadoIntento.REGISTRADO);
        intento.setPago(pagoHistorialRepository.getReferenceById(idPago));
    }

    /** Los que Mercado Pago ya respondió, siguen sin registrarse y se abrieron antes de ese momento. */
    @Transactional(readOnly = true)
    public List<IntentoCobroTarjeta> sinRegistrar(LocalDateTime antesDe) {
        return intentos.findByEstadoAndMpPaymentIdNotNullAndCreadoBeforeOrderByIdIntentoAsc(EstadoIntento.ABIERTO, antesDe);
    }

    public CobroRequestDTO pedido(IntentoCobroTarjeta intento) {
        return mapper.readValue(intento.getPedido(), CobroRequestDTO.class);
    }

    public PresupuestoDTO detalle(IntentoCobroTarjeta intento) {
        return mapper.readValue(intento.getDetalle(), PresupuestoDTO.class);
    }
}
