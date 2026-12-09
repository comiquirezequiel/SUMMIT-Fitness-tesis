package com.summit.backend.service.facial;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.model.*;
import com.summit.backend.repository.PlantillaFacialRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Renovación lenta del alta facial: una captura por mes como mucho, nunca las fijas, nada si hubo una anulación, y solo
 * con lecturas de varios días que se parecen entre sí y al alta.
 */
class RenovacionAltaTest extends PruebaIntegracion {

    @Autowired RenovacionAlta renovacion;
    @Autowired PlantillaFacialRepository plantillas;
    @Autowired CifradoFacial cifrado;
    @Autowired ReconocimientoFacialService facial;

    private static final LocalDateTime AHORA = LocalDateTime.of(2027, 3, 15, 3, 30);

    /** Vector normalizado con los valores dados en las posiciones dadas: {posición, valor, posición, valor...}. */
    private static byte[] vector(double... posicionYValor) {
        float[] v = new float[CifradoFacial.DIMENSION];
        double suma = 0;
        for (int i = 0; i < posicionYValor.length; i += 2) {
            v[(int) posicionYValor[i]] = (float) posicionYValor[i + 1];
            suma += posicionYValor[i + 1] * posicionYValor[i + 1];
        }
        ByteBuffer b = ByteBuffer.allocate(CifradoFacial.BYTES_VECTOR).order(ByteOrder.LITTLE_ENDIAN);
        for (float x : v) {
            b.putFloat((float) (x / Math.sqrt(suma)));
        }
        return b.array();
    }

    private PlantillaFacial guardar(Usuario persona, TipoPlantillaFacial tipo, byte[] vector, Double puntaje,
                                    LocalDateTime cuando) {
        return plantillas.save(PlantillaFacial.builder().usuario(persona).tipo(tipo)
                .vectorCifrado(cifrado.cifrar(vector, persona.getIdUsuario())).puntaje(puntaje).fechaCreacion(cuando)
                .build());
    }

    // 5 capturas de frente (iguales entre sí), del alta de hace dos meses
    private List<PlantillaFacial> alta(Usuario persona, LocalDateTime cuando) {
        return java.util.stream.IntStream.range(0, 5)
                .mapToObj(i -> guardar(persona, TipoPlantillaFacial.ALTA, vector(0, 1), null, cuando)).toList();
    }

    // Una lectura de un ingreso: la misma cara (0,8 hacia el alta) con algo propio de ese día. Entre dos lecturas de días
    // distintos el parecido es 0,64; con el alta, 0,8
    private PlantillaFacial lectura(Usuario persona, int hace, double puntaje, int propio) {
        return guardar(persona, TipoPlantillaFacial.RECIENTE, vector(0, 0.8, 10 + propio, 0.6), puntaje,
                AHORA.minusDays(hace));
    }

    private Usuario conLecturasDeVariosDias() {
        Usuario socio = socio();
        alta(socio, AHORA.minusDays(60));
        lectura(socio, 10, 0.80, 0);
        lectura(socio, 8, 0.80, 1);
        lectura(socio, 6, 0.80, 2);
        lectura(socio, 4, 0.80, 3);
        lectura(socio, 1, 0.80, 4);
        return socio;
    }

    private List<PlantillaFacial> delTipo(Usuario persona, TipoPlantillaFacial tipo) {
        return plantillas.findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(persona.getIdUsuario(), tipo);
    }

    @Test
    void cambiaUnaCapturaDelAltaPorLaLecturaMasViejaYDejaLasFijas() {
        Usuario socio = conLecturasDeVariosDias();
        List<PlantillaFacial> antes = delTipo(socio, TipoPlantillaFacial.ALTA);
        PlantillaFacial masVieja = delTipo(socio, TipoPlantillaFacial.RECIENTE).get(0);
        String version = facial.version();

        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.RENOVADA);

        List<PlantillaFacial> despues = delTipo(socio, TipoPlantillaFacial.ALTA);
        assertThat(despues).hasSize(5);
        // Las dos primeras originales siguen; se fue la tercera (la más vieja después de las fijas)
        assertThat(despues).extracting(PlantillaFacial::getIdPlantilla)
                .contains(antes.get(0).getIdPlantilla(), antes.get(1).getIdPlantilla())
                .doesNotContain(antes.get(2).getIdPlantilla());
        PlantillaFacial nueva = despues.get(despues.size() - 1);
        assertThat(nueva.isRenovada()).isTrue();
        assertThat(nueva.getFechaCreacion()).isEqualTo(AHORA);
        assertThat(cifrado.descifrar(nueva.getVectorCifrado(), socio.getIdUsuario()))
                .isEqualTo(cifrado.descifrar(masVieja.getVectorCifrado(), socio.getIdUsuario()));
        // La lectura pasó al alta: ya no está entre las recientes
        assertThat(delTipo(socio, TipoPlantillaFacial.RECIENTE)).hasSize(4)
                .extracting(PlantillaFacial::getIdPlantilla).doesNotContain(masVieja.getIdPlantilla());
        // La cámara se entera: cambió la versión de la galería
        assertThat(facial.version()).isNotEqualTo(version);

        ReconocimientoFacialService.EstadoSocioDTO estado = facial.estadoSocio(socio.getIdUsuario());
        assertThat(estado.capturasAlta()).isEqualTo(5);
        assertThat(estado.capturasRenovadas()).isEqualTo(1);
        assertThat(estado.ultimaRenovacion()).isEqualTo(AHORA);
    }

    @Test
    void comoMuchoUnaPorMes() {
        Usuario socio = conLecturasDeVariosDias();
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.RENOVADA);
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.ESPERA);
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA.plusDays(29))).isEqualTo(RenovacionAlta.Resultado.ESPERA);
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA.plusDays(30))).isEqualTo(RenovacionAlta.Resultado.RENOVADA);
    }

    @Test
    void unAltaDeMenosDeUnMesNoSeToca() {
        Usuario socio = socio();
        alta(socio, AHORA.minusDays(20));
        lectura(socio, 10, 0.8, 0);
        lectura(socio, 8, 0.8, 1);
        lectura(socio, 6, 0.8, 2);
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.ESPERA);
    }

    @Test
    void conUnIngresoAnuladoHacePocoNoSeRenueva() {
        Usuario socio = conLecturasDeVariosDias();
        logAsistenciaRepository.save(LogAsistencia.builder().usuario(socio).fechaHora(AHORA.minusDays(12))
                .tipoEvento(TipoEventoAsistencia.INGRESO_MOLINETE).resultado(ResultadoAsistencia.ANULADO)
                .resultadoAnulado(ResultadoAsistencia.PERMITIDO).metodo(MetodoIngreso.FACIAL).puntajeFacial(0.7)
                .fechaAnulacion(AHORA.minusDays(12)).motivoAnulacion("No es esta persona").build());

        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA))
                .isEqualTo(RenovacionAlta.Resultado.ANULACION_RECIENTE);
        // Pasados 30 días de la anulación, sí
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA.plusDays(19)))
                .isEqualTo(RenovacionAlta.Resultado.RENOVADA);
    }

    @Test
    void lasLecturasTienenQueSerDeVariosDias() {
        Usuario socio = socio();
        alta(socio, AHORA.minusDays(60));
        for (int i = 0; i < 5; i++) {
            lectura(socio, 5, 0.8, i);
        }
        lectura(socio, 4, 0.8, 5);
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.POCOS_DIAS);
    }

    @Test
    void sinUnaLecturaQueCumplaTodoNoSeTocaNada() {
        // Puntajes bajos
        Usuario bajos = socio();
        alta(bajos, AHORA.minusDays(60));
        lectura(bajos, 10, 0.60, 0);
        lectura(bajos, 8, 0.62, 1);
        lectura(bajos, 6, 0.64, 2);
        assertThat(renovacion.renovar(bajos.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.SIN_LECTURA);

        // Lecturas que no se parecen entre sí (cada una sale hacia otro lado): podría haber más de una persona
        Usuario distintas = socio();
        alta(distintas, AHORA.minusDays(60));
        for (int i = 0; i < 3; i++) {
            guardar(distintas, TipoPlantillaFacial.RECIENTE, vector(0, 0.6, 10 + i, 0.8), 0.8, AHORA.minusDays(10 - 2L * i));
        }
        assertThat(renovacion.renovar(distintas.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.SIN_LECTURA);

        // Lecturas de hace menos de 2 días (todavía se podría anular ese ingreso)
        Usuario nuevas = socio();
        alta(nuevas, AHORA.minusDays(60));
        lectura(nuevas, 1, 0.8, 0);
        guardar(nuevas, TipoPlantillaFacial.RECIENTE, vector(0, 0.8, 11, 0.6), 0.8, AHORA.minusHours(30));
        guardar(nuevas, TipoPlantillaFacial.RECIENTE, vector(0, 0.8, 12, 0.6), 0.8, AHORA.minusHours(3));
        assertThat(renovacion.renovar(nuevas.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.SIN_LECTURA);

        assertThat(delTipo(bajos, TipoPlantillaFacial.ALTA)).noneMatch(PlantillaFacial::isRenovada);
        assertThat(delTipo(distintas, TipoPlantillaFacial.ALTA)).noneMatch(PlantillaFacial::isRenovada);
    }

    @Test
    void conSoloLasCapturasFijasNoHayLugar() {
        Usuario socio = socio();
        guardar(socio, TipoPlantillaFacial.ALTA, vector(0, 1), null, AHORA.minusDays(60));
        guardar(socio, TipoPlantillaFacial.ALTA, vector(0, 1), null, AHORA.minusDays(60));
        lectura(socio, 10, 0.8, 0);
        lectura(socio, 8, 0.8, 1);
        lectura(socio, 6, 0.8, 2);
        assertThat(renovacion.renovar(socio.getIdUsuario(), AHORA)).isEqualTo(RenovacionAlta.Resultado.SIN_LUGAR);
    }

    @Test
    void conLosMesesSeVanRenovandoLasOtrasTresPeroLasFijasQuedan() {
        Usuario socio = socio();
        List<PlantillaFacial> originales = alta(socio, AHORA.minusDays(60));
        for (int mes = 0; mes < 6; mes++) {
            LocalDateTime cuando = AHORA.plusDays(31L * mes);
            for (int k = 0; k < 3; k++) {
                guardar(socio, TipoPlantillaFacial.RECIENTE, vector(0, 0.8, 20 + 3 * mes + k, 0.6), 0.8,
                        cuando.minusDays(9 - 3L * k));
            }
            assertThat(renovacion.renovar(socio.getIdUsuario(), cuando)).isEqualTo(RenovacionAlta.Resultado.RENOVADA);
        }
        List<PlantillaFacial> alta = delTipo(socio, TipoPlantillaFacial.ALTA);
        assertThat(alta).hasSize(5);
        assertThat(alta).filteredOn(p -> !p.isRenovada()).extracting(PlantillaFacial::getIdPlantilla)
                .containsExactly(originales.get(0).getIdPlantilla(), originales.get(1).getIdPlantilla());
        assertThat(alta).filteredOn(PlantillaFacial::isRenovada).hasSize(3);
    }

    @Test
    void elAltaNuevaBorraLasRenovadas() {
        Usuario socio = conLecturasDeVariosDias();
        renovacion.renovar(socio.getIdUsuario(), AHORA);
        facial.enrolar(socio.getDni(), List.of(CifradoFacial.base64(vector(1, 1))), true);
        assertThat(delTipo(socio, TipoPlantillaFacial.ALTA)).singleElement()
                .satisfies(p -> assertThat(p.isRenovada()).isFalse());
        assertThat(facial.estadoSocio(socio.getIdUsuario()).capturasRenovadas()).isZero();
    }
}
