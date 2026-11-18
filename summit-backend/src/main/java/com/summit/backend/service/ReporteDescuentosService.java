package com.summit.backend.service;

import com.summit.backend.model.PagoHistorial;
import com.summit.backend.repository.PagoHistorialRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reporte de descuentos por empleado (auditoría integral, F-05). El tope de recepción frena un descuento grande, pero
 * no muchos chicos: acá el dueño ve quién descontó, cuánto, con qué motivo y a quién, y cuántas matrículas bonificó.
 * Cuentan los cobros aprobados y sin anular, por la fecha en que se cobraron.
 */
@Service
@RequiredArgsConstructor
public class ReporteDescuentosService {

    // Los descuentos especiales que se listan uno por uno (los más recientes); el total por empleado incluye todos
    static final int MAXIMO_DETALLE = 300;

    private final PagoHistorialRepository pagos;

    /** Lo que descontó cada empleado. Los cobros automáticos (sin empleado) van como "Sistema". */
    public record PorEmpleado(String empleado, long cobrosConDescuento, BigDecimal totalDescontado,
                              long descuentosEspeciales, BigDecimal totalEspeciales, long matriculasBonificadas,
                              BigDecimal porcentajeDelPrecio) {
    }

    /** Un descuento especial (con motivo escrito a mano): el que más conviene revisar. */
    public record Especial(Long idPago, LocalDateTime fecha, String socio, String plan, BigDecimal precioLista,
                           BigDecimal descuento, String motivo, String empleado) {
    }

    public record Reporte(LocalDate desde, LocalDate hasta, long cobrosConDescuento, BigDecimal totalDescontado,
                          long matriculasBonificadas, List<PorEmpleado> porEmpleado, List<Especial> especiales,
                          boolean detalleRecortado) {
    }

    private static final class Acumulado {
        long cobros;
        BigDecimal total = BigDecimal.ZERO;
        long especiales;
        BigDecimal totalEspeciales = BigDecimal.ZERO;
        long matriculas;
        BigDecimal precioLista = BigDecimal.ZERO;
    }

    /** Del período (por defecto, el mes en curso hasta hoy). */
    @Transactional(readOnly = true)
    public Reporte reporte(LocalDate desde, LocalDate hasta) {
        LocalDate fin = hasta != null ? hasta : LocalDate.now();
        LocalDate inicio = desde != null ? desde : fin.withDayOfMonth(1);
        if (inicio.isAfter(fin)) {
            throw new IllegalArgumentException("La fecha desde no puede ser posterior a la fecha hasta");
        }
        if (inicio.plusYears(1).isBefore(fin)) {
            throw new IllegalArgumentException("El reporte de descuentos abarca como máximo un año");
        }

        Map<String, Acumulado> porEmpleado = new LinkedHashMap<>();
        List<Especial> especiales = new ArrayList<>();
        long cobros = 0;
        long matriculas = 0;
        BigDecimal total = BigDecimal.ZERO;
        int especialesVistos = 0;
        for (PagoHistorial p : pagos.conDescuentoEntre(inicio.atStartOfDay(), fin.plusDays(1).atStartOfDay())) {
            String empleado = p.getRegistradoPor() != null ? p.getRegistradoPor().getNombreCompleto() : "Sistema";
            Acumulado a = porEmpleado.computeIfAbsent(empleado, k -> new Acumulado());
            BigDecimal descuento = p.getDescuentoNombre() != null && p.getDescuentoMonto() != null
                    ? p.getDescuentoMonto() : BigDecimal.ZERO;
            if (descuento.signum() > 0) {
                a.cobros++;
                a.total = a.total.add(descuento);
                if (p.getPrecioLista() != null) {
                    a.precioLista = a.precioLista.add(p.getPrecioLista());
                }
                cobros++;
                total = total.add(descuento);
            }
            boolean especial = p.getDescuentoNombre() != null && p.getDescuentoNombre().startsWith("Especial:");
            if (especial && descuento.signum() > 0) {
                a.especiales++;
                a.totalEspeciales = a.totalEspeciales.add(descuento);
                if (especialesVistos++ < MAXIMO_DETALLE) {
                    especiales.add(new Especial(p.getIdPago(), p.getFechaPago(), p.getUsuario().getNombreCompleto(),
                            p.getPlan().getNombrePlan(), p.getPrecioLista(), descuento,
                            p.getDescuentoNombre().substring("Especial:".length()).strip(), empleado));
                }
            }
            if (p.getMatriculaMonto() != null && p.getMatriculaMonto().signum() == 0) {
                a.matriculas++;
                matriculas++;
            }
        }

        List<PorEmpleado> filas = porEmpleado.entrySet().stream()
                .map(e -> {
                    Acumulado a = e.getValue();
                    BigDecimal porcentaje = a.precioLista.signum() > 0
                            ? a.total.multiply(BigDecimal.valueOf(100)).divide(a.precioLista, 1, java.math.RoundingMode.HALF_UP)
                            : null;
                    return new PorEmpleado(e.getKey(), a.cobros, a.total, a.especiales, a.totalEspeciales, a.matriculas, porcentaje);
                })
                .sorted(Comparator.comparing(PorEmpleado::totalDescontado).reversed())
                .toList();
        return new Reporte(inicio, fin, cobros, total, matriculas, filas, especiales, especialesVistos > MAXIMO_DETALLE);
    }
}
