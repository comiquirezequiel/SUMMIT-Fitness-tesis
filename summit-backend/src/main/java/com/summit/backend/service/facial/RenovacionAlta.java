package com.summit.backend.service.facial;

import com.summit.backend.model.MetodoIngreso;
import com.summit.backend.model.PlantillaFacial;
import com.summit.backend.model.ResultadoAsistencia;
import com.summit.backend.model.TipoPlantillaFacial;
import com.summit.backend.repository.LogAsistenciaRepository;
import com.summit.backend.repository.PlantillaFacialRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Renovación lenta del alta facial: para que la cámara siga a la persona cuando la cara cambia con los años, sin rehacer
 * el alta. Una vez por día (y al arrancar), a cada persona enrolada se le puede cambiar UNA captura del alta por una de
 * sus lecturas recientes, si se cumple todo esto:
 * <ul>
 *   <li>Pasaron {@code cada-dias} (30) desde el alta o desde la última renovación: como mucho una por mes.</li>
 *   <li>No le anularon ningún ingreso por la cámara en los últimos {@code sin-anulaciones-dias} (30): si la cámara la
 *       confundió hace poco, no se toca nada.</li>
 *   <li>Sus lecturas recientes son de {@code dias-distintos} (3) días distintos o más.</li>
 *   <li>La lectura elegida tiene puntaje {@code puntaje-min} (0,65) o más, tiene {@code espera-dias} (2) días o más (ya
 *       nadie puede anular ese ingreso), se parece a las lecturas de los otros días ({@code consistencia-min}, 0,60 en
 *       promedio, con al menos 2 días más) y a las capturas del alta de ahora ({@code parecido-alta-min}, 0,53, el mismo
 *       que pide la cámara para guardar una lectura).</li>
 * </ul>
 * Las primeras {@code fijas} (2) capturas originales del alta no se reemplazan nunca: se va la captura más vieja de las
 * demás. La lectura pasa a ser parte del alta (y deja de estar entre las recientes).
 *
 * <p>Por qué despacio: si la cámara confunde a alguien muy parecido (un hermano) y nadie lo anula, esa lectura podría
 * terminar en el alta y el perfil se iría corriendo hacia la otra persona. Con una captura por mes, las fijas y el freno
 * por anulaciones, para eso harían falta meses de errores sin que nadie los vea. Reduce el riesgo, no lo elimina.</p>
 */
@Service
public class RenovacionAlta {

    private static final Logger log = LoggerFactory.getLogger(RenovacionAlta.class);

    public enum Resultado {
        RENOVADA,
        SIN_ALTA,              // no tiene un alta del reconocedor actual
        ESPERA,                // el alta o la última renovación tienen menos de cada-dias
        ANULACION_RECIENTE,    // le anularon un ingreso por la cámara hace poco
        SIN_LUGAR,             // el alta tiene solo las capturas fijas
        POCOS_DIAS,            // las lecturas recientes no son de suficientes días distintos
        SIN_LECTURA            // ninguna lectura cumple todo
    }

    private final PlantillaFacialRepository plantillas;
    private final LogAsistenciaRepository logs;
    private final CifradoFacial cifrado;
    private final ConfiguracionFacial configuracion;
    private final TransactionTemplate transacciones;
    private final boolean activa;
    private final int cadaDias;
    private final int sinAnulacionesDias;
    private final int fijas;
    private final int diasDistintos;
    private final int esperaDias;
    private final double puntajeMin;
    private final double consistenciaMin;
    private final double parecidoAltaMin;

    public RenovacionAlta(PlantillaFacialRepository plantillas, LogAsistenciaRepository logs, CifradoFacial cifrado,
                          ConfiguracionFacial configuracion, TransactionTemplate transacciones,
                          @Value("${summit.facial.renovacion.activa:true}") boolean activa,
                          @Value("${summit.facial.renovacion.cada-dias:30}") int cadaDias,
                          @Value("${summit.facial.renovacion.sin-anulaciones-dias:30}") int sinAnulacionesDias,
                          @Value("${summit.facial.renovacion.fijas:2}") int fijas,
                          @Value("${summit.facial.renovacion.dias-distintos:3}") int diasDistintos,
                          @Value("${summit.facial.renovacion.espera-dias:2}") int esperaDias,
                          @Value("${summit.facial.renovacion.puntaje-min:0.65}") double puntajeMin,
                          @Value("${summit.facial.renovacion.consistencia-min:0.60}") double consistenciaMin,
                          @Value("${summit.facial.renovacion.parecido-alta-min:0.53}") double parecidoAltaMin) {
        this.plantillas = plantillas;
        this.logs = logs;
        this.cifrado = cifrado;
        this.configuracion = configuracion;
        this.transacciones = transacciones;
        this.activa = activa;
        this.cadaDias = Math.max(1, cadaDias);
        this.sinAnulacionesDias = Math.max(0, sinAnulacionesDias);
        this.fijas = Math.max(1, fijas);
        this.diasDistintos = Math.max(2, diasDistintos);
        this.esperaDias = Math.max(1, esperaDias);
        this.puntajeMin = puntajeMin;
        this.consistenciaMin = consistenciaMin;
        this.parecidoAltaMin = parecidoAltaMin;
    }

    /** A las 3:30 y también al arrancar: la PC del gimnasio suele estar apagada de noche. */
    @Scheduled(cron = "0 30 3 * * ?")
    @EventListener(ApplicationReadyEvent.class)
    public void renovarSegunElHorario() {
        if (!activa || !configuracion.habilitado()) {
            return;
        }
        int renovadas = renovarTodas(LocalDateTime.now());
        if (renovadas > 0) {
            log.info("Ingreso facial: se renovó una captura del alta de {} persona(s)", renovadas);
        }
    }

    /** Revisa a todas las personas enroladas, cada una en su transacción. Devuelve a cuántas se les renovó el alta. */
    public int renovarTodas(LocalDateTime ahora) {
        int renovadas = 0;
        for (Long idUsuario : plantillas.usuariosEnrolados()) {
            try {
                if (transacciones.execute(estado -> renovar(idUsuario, ahora)) == Resultado.RENOVADA) {
                    renovadas++;
                }
            } catch (RuntimeException e) {
                log.warn("No se pudo revisar la renovación del alta facial del usuario {}", idUsuario, e);
            }
        }
        return renovadas;
    }

    private record Lectura(PlantillaFacial plantilla, float[] vector, LocalDate dia) {}

    /** Para una persona (dentro de una transacción). */
    public Resultado renovar(Long idUsuario, LocalDateTime ahora) {
        List<PlantillaFacial> alta = plantillas.findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(
                idUsuario, TipoPlantillaFacial.ALTA).stream().filter(p -> CifradoFacial.vigente(p.getVectorCifrado()))
                .toList();
        if (alta.isEmpty()) {
            return Resultado.SIN_ALTA;
        }
        LocalDateTime ultimoCambio = alta.stream().map(PlantillaFacial::getFechaCreacion)
                .max(Comparator.naturalOrder()).orElseThrow();
        if (ultimoCambio.isAfter(ahora.minusDays(cadaDias))) {
            return Resultado.ESPERA;
        }
        if (logs.existsByUsuarioIdUsuarioAndMetodoAndResultadoAndFechaAnulacionAfter(idUsuario, MetodoIngreso.FACIAL,
                ResultadoAsistencia.ANULADO, ahora.minusDays(sinAnulacionesDias))) {
            return Resultado.ANULACION_RECIENTE;
        }
        // Las fijas: las primeras capturas originales. Se va la más vieja del resto
        List<PlantillaFacial> fijasDelAlta = alta.stream().filter(p -> !p.isRenovada()).limit(fijas).toList();
        PlantillaFacial reemplazada = alta.stream().filter(p -> !fijasDelAlta.contains(p))
                .min(Comparator.comparing(PlantillaFacial::getFechaCreacion)
                        .thenComparing(PlantillaFacial::getIdPlantilla))
                .orElse(null);
        if (reemplazada == null) {
            return Resultado.SIN_LUGAR;
        }

        List<Lectura> lecturas = new ArrayList<>();
        for (PlantillaFacial p : plantillas.findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(
                idUsuario, TipoPlantillaFacial.RECIENTE)) {
            if (CifradoFacial.vigente(p.getVectorCifrado())) {
                lecturas.add(new Lectura(p, numeros(cifrado.descifrar(p.getVectorCifrado(), idUsuario)),
                        p.getFechaCreacion().toLocalDate()));
            }
        }
        if (lecturas.stream().map(Lectura::dia).distinct().count() < diasDistintos) {
            return Resultado.POCOS_DIAS;
        }
        List<float[]> vectoresAlta = alta.stream()
                .map(p -> numeros(cifrado.descifrar(p.getVectorCifrado(), idUsuario))).toList();

        Lectura elegida = null;
        double mejor = -2;
        for (Lectura l : lecturas) {
            Double puntaje = l.plantilla().getPuntaje();
            if (puntaje == null || puntaje < puntajeMin || l.plantilla().getFechaCreacion().isAfter(ahora.minusDays(esperaDias))) {
                continue;
            }
            List<Lectura> deOtrosDias = lecturas.stream().filter(o -> !o.dia().equals(l.dia())).toList();
            Set<LocalDate> otrosDias = deOtrosDias.stream().map(Lectura::dia).collect(Collectors.toSet());
            if (otrosDias.size() < diasDistintos - 1) {
                continue;
            }
            double consistencia = deOtrosDias.stream().mapToDouble(o -> similitud(l.vector(), o.vector()))
                    .average().orElse(-1);
            double conElAlta = vectoresAlta.stream().mapToDouble(a -> similitud(l.vector(), a)).max().orElse(-1);
            if (consistencia >= consistenciaMin && conElAlta >= parecidoAltaMin && consistencia > mejor) {
                elegida = l;
                mejor = consistencia;
            }
        }
        if (elegida == null) {
            return Resultado.SIN_LECTURA;
        }

        PlantillaFacial lectura = elegida.plantilla();
        // Una fila nueva (id nuevo): así cambia la versión de la galería y la cámara la recarga
        plantillas.save(PlantillaFacial.builder()
                .usuario(lectura.getUsuario())
                .tipo(TipoPlantillaFacial.ALTA)
                .vectorCifrado(lectura.getVectorCifrado())
                .puntaje(lectura.getPuntaje())
                .log(lectura.getLog())
                .renovada(true)
                .fechaCreacion(ahora)
                .build());
        plantillas.delete(reemplazada);
        plantillas.delete(lectura);
        log.info("Ingreso facial: se renovó una captura del alta del usuario {} con su lectura del {} (puntaje {}, "
                + "parecido con los otros días {})", idUsuario, elegida.dia(), lectura.getPuntaje(),
                String.format(java.util.Locale.ROOT, "%.2f", mejor));
        return Resultado.RENOVADA;
    }

    private static float[] numeros(byte[] bytes) {
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] v = new float[CifradoFacial.DIMENSION];
        for (int i = 0; i < v.length; i++) {
            v[i] = b.getFloat();
        }
        return v;
    }

    // Los vectores vienen normalizados de summit-facial: el producto es el coseno
    private static double similitud(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) {
            s += (double) a[i] * b[i];
        }
        return s;
    }
}
