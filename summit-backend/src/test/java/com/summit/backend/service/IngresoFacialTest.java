package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.CheckInResponse;
import com.summit.backend.model.*;
import com.summit.backend.repository.ConsentimientoBiometricoRepository;
import com.summit.backend.repository.PlantillaFacialRepository;
import com.summit.backend.security.DispositivoFacialFilter;
import com.summit.backend.service.facial.CifradoFacial;
import com.summit.backend.service.facial.EventosFaciales;
import com.summit.backend.service.facial.ReconocimientoFacialService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Ingreso por reconocimiento facial: alta con consentimiento, vectores cifrados, las mismas reglas que con el DNI,
 * lecturas recientes que rotan, borrado con la baja y permisos del servicio de la cámara.
 */
class IngresoFacialTest extends PruebaIntegracion {

    private static final String TOKEN_CAMARA = "token-de-prueba-del-servicio-de-la-camara-facial";

    @Autowired ReconocimientoFacialService facial;
    @Autowired CifradoFacial cifrado;
    @Autowired EventosFaciales eventos;
    @Autowired PlantillaFacialRepository plantillas;
    @Autowired ConsentimientoBiometricoRepository consentimientos;
    @Autowired SocioService socios;

    /** Vector normalizado de DIMENSION valores con un 1 en la posición i, en base64 (float32 little-endian). */
    private static String vector(int i) {
        ByteBuffer b = ByteBuffer.allocate(CifradoFacial.BYTES_VECTOR).order(ByteOrder.LITTLE_ENDIAN);
        for (int k = 0; k < CifradoFacial.DIMENSION; k++) {
            b.putFloat(k == i ? 1f : 0f);
        }
        return Base64.getEncoder().encodeToString(b.array());
    }

    private Usuario enrolado(Usuario socio) {
        facial.enrolar(socio.getDni(), List.of(vector(0), vector(1)), true);
        return socio;
    }

    @Test
    void elAltaGuardaLosVectoresCifradosYRegistraElConsentimiento() {
        Usuario socio = enrolado(socio());

        List<PlantillaFacial> guardadas = plantillas.findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(
                socio.getIdUsuario(), TipoPlantillaFacial.ALTA);
        assertThat(guardadas).hasSize(2);
        byte[] original = Base64.getDecoder().decode(vector(0));
        assertThat(guardadas.get(0).getVectorCifrado()).hasSize(12 + 1536 + 16).isNotEqualTo(original);

        ReconocimientoFacialService.SocioPlantillasDTO galeria = facial.galeria().socios().stream()
                .filter(s -> s.idUsuario().equals(socio.getIdUsuario())).findFirst().orElseThrow();
        assertThat(galeria.plantillas()).extracting(ReconocimientoFacialService.PlantillaDTO::vector)
                .containsExactly(vector(0), vector(1));
        assertThat(consentimientos.findByUsuarioIdUsuarioAndFechaRetiroIsNull(socio.getIdUsuario())).singleElement()
                .satisfies(c -> assertThat(c.getFecha()).isNotNull());
    }

    @Test
    void sinConsentimientoNoSeEnrola() {
        Usuario socio = socio();
        assertThatThrownBy(() -> facial.enrolar(socio.getDni(), List.of(vector(0)), false))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("consentimiento");
        assertThat(plantillas.existsByUsuarioIdUsuario(socio.getIdUsuario())).isFalse();
    }

    @Test
    void rechazaVectoresQueNoSonDeSummitFacialYAlPersonal() {
        Usuario socio = socio();
        String sinNormalizar = Base64.getEncoder().encodeToString(new byte[CifradoFacial.BYTES_VECTOR]);
        assertThatThrownBy(() -> facial.enrolar(socio.getDni(), List.of(sinNormalizar), true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("normalizado");
        assertThatThrownBy(() -> facial.enrolar(socio.getDni(), List.of("corto"), true))
                .isInstanceOf(IllegalArgumentException.class);
        // Un vector de solo SFace (128 valores, de antes de la V7) ya no se acepta
        ByteBuffer viejo = ByteBuffer.allocate(128 * 4).order(ByteOrder.LITTLE_ENDIAN).putFloat(1f);
        assertThatThrownBy(() -> facial.enrolar(socio.getDni(),
                List.of(Base64.getEncoder().encodeToString(viejo.array())), true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("384");
        Usuario recepcion = usuario(Rol.RECEPCION);
        assertThatThrownBy(() -> facial.enrolar(recepcion.getDni(), List.of(vector(0)), true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("para los socios y los profesores");
    }

    @Test
    void unVectorCopiadoAOtroSocioNoSeDescifra() {
        byte[] guardado = cifrado.cifrar(Base64.getDecoder().decode(vector(3)), 1L);
        assertThat(cifrado.descifrar(guardado, 1L)).isEqualTo(Base64.getDecoder().decode(vector(3)));
        assertThatThrownBy(() -> cifrado.descifrar(guardado, 2L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void elIngresoFacialAplicaLasMismasReglasYQuedaRegistradoConElPuntaje() {
        Usuario alDia = enrolado(socioAlDia());
        CheckInResponse ficha = facial.ingreso(alDia.getIdUsuario(), 0.81, null).ficha();
        assertThat(ficha.isPermitido()).isTrue();
        assertThat(ficha.getMetodo()).isEqualTo("FACIAL");
        LogAsistencia log = logAsistenciaRepository.findById(ficha.getIdLog()).orElseThrow();
        assertThat(log.getMetodo()).isEqualTo(MetodoIngreso.FACIAL);
        assertThat(log.getPuntajeFacial()).isEqualTo(0.81);

        Usuario vencido = socio();
        membresia(vencido, plan(10000, null), hoy().minusDays(10));
        apto(vencido, hoy().plusDays(100), EstadoLegalCertificado.VIGENTE);
        enrolado(vencido);
        CheckInResponse denegado = facial.ingreso(vencido.getIdUsuario(), 0.7, null).ficha();
        assertThat(denegado.isPermitido()).isFalse();
        assertThat(denegado.getResultado()).isEqualTo(ResultadoAsistencia.DENEGADO_CUOTA_VENCIDA.name());
        assertThat(logAsistenciaRepository.findById(denegado.getIdLog()).orElseThrow().getMetodo())
                .isEqualTo(MetodoIngreso.FACIAL);
    }

    @Test
    void conDniElRegistroQuedaComoDni() {
        Usuario socio = socioAlDia();
        CheckInResponse ficha = asistencia.verificarAccesoMolinete(socio.getDni());
        assertThat(ficha.getMetodo()).isEqualTo("DNI");
        assertThat(logAsistenciaRepository.findById(ficha.getIdLog()).orElseThrow().getPuntajeFacial()).isNull();
    }

    @Autowired AsistenciaService asistencia;

    @Test
    void lasLecturasRecientesRotanYLasDelAltaNoSeTocan() {
        Usuario socio = enrolado(socioAlDia());
        String versionAntes = facial.version();
        for (int i = 0; i < 7; i++) {
            assertThat(facial.ingreso(socio.getIdUsuario(), 0.8, vector(10 + i)).guardadaEnGaleria()).isTrue();
        }
        assertThat(plantillas.countByUsuarioIdUsuarioAndTipo(socio.getIdUsuario(), TipoPlantillaFacial.ALTA)).isEqualTo(2);
        List<PlantillaFacial> recientes = plantillas.findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(
                socio.getIdUsuario(), TipoPlantillaFacial.RECIENTE);
        assertThat(recientes).hasSize(5);
        assertThat(recientes).allSatisfy(p -> assertThat(p.getLog()).isNotNull());
        // Quedaron las 5 últimas: la más vieja que queda es la tercera lectura
        assertThat(cifrado.descifrar(recientes.get(0).getVectorCifrado(), socio.getIdUsuario()))
                .isEqualTo(Base64.getDecoder().decode(vector(12)));
        assertThat(facial.version()).isNotEqualTo(versionAntes);
    }

    @Test
    void unAltaDelReconocedorAnteriorQuedaPeroSeMarcaParaRehacer() {
        Usuario socio = socio();
        // Como quedaron en la base los vectores de antes de la V7: 128 valores de SFace, cifrados (540 bytes)
        byte[] viejo = ByteBuffer.allocate(128 * 4).order(ByteOrder.LITTLE_ENDIAN).putFloat(1f).array();
        plantillas.save(PlantillaFacial.builder().usuario(socio).tipo(TipoPlantillaFacial.ALTA)
                .vectorCifrado(cifrado.cifrar(viejo, socio.getIdUsuario())).build());

        ReconocimientoFacialService.EstadoSocioDTO estado = facial.estadoSocio(socio.getIdUsuario());
        assertThat(estado.enrolado()).isFalse();
        assertThat(estado.altaDesactualizada()).isTrue();
        assertThat(estado.capturasAlta()).isZero();
        // La galería lo sigue mandando tal cual: summit-facial lo descarta por el tamaño
        assertThat(facial.galeria().socios()).anySatisfy(s -> assertThat(s.idUsuario()).isEqualTo(socio.getIdUsuario()));

        // Al rehacer el alta se borra el viejo
        enrolado(socio);
        estado = facial.estadoSocio(socio.getIdUsuario());
        assertThat(estado.enrolado()).isTrue();
        assertThat(estado.altaDesactualizada()).isFalse();
        assertThat(plantillas.findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(socio.getIdUsuario(),
                TipoPlantillaFacial.ALTA)).allSatisfy(pl -> assertThat(CifradoFacial.vigente(pl.getVectorCifrado())).isTrue());
    }

    @Test
    void laBajaDelSocioBorraSusDatosFaciales() {
        Usuario socio = enrolado(socioAlDia());
        Usuario admin = usuario(Rol.ADMIN);
        socios.cancelarSocio(socio.getIdUsuario(), admin.getEmail());
        assertThat(plantillas.existsByUsuarioIdUsuario(socio.getIdUsuario())).isFalse();
        // El consentimiento queda como retirado (cuándo y por quién), para poder acreditar que lo había dado
        assertThat(consentimientos.findByUsuarioIdUsuarioAndFechaRetiroIsNull(socio.getIdUsuario())).isEmpty();
        assertThat(consentimientos.findAll()).filteredOn(c -> c.getUsuario().getIdUsuario().equals(socio.getIdUsuario()))
                .singleElement().satisfies(c -> {
                    assertThat(c.getFechaRetiro()).isNotNull();
                    assertThat(c.getRetiradoPor().getIdUsuario()).isEqualTo(admin.getIdUsuario());
                });
        assertThat(facial.estadoSocio(socio.getIdUsuario()).consentimiento()).isNull();
        assertThatThrownBy(() -> facial.ingreso(socio.getIdUsuario(), 0.8, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void laVersionDeAntesDejaVerSiLaCamaraEstabaAlDia() {
        Usuario socio = enrolado(socioAlDia());
        Usuario otro = enrolado(socioAlDia());
        String alDia = facial.version();
        ReconocimientoFacialService.IngresoFacialDTO conLectura = facial.ingreso(socio.getIdUsuario(), 0.8, vector(20));
        assertThat(conLectura.versionAntes()).isEqualTo(alDia); // la cámara tenía esta: puede adoptar la nueva
        assertThat(conLectura.version()).isEqualTo(facial.version()).isNotEqualTo(alDia);

        // Recepción anula ese ingreso (se borra su lectura) y, antes de que la cámara pregunte, entra otro socio
        asistencia.anularIngreso(conLectura.ficha().getIdLog(), null, usuario(Rol.RECEPCION).getEmail());
        assertThat(facial.ingreso(otro.getIdUsuario(), 0.8, vector(21)).versionAntes())
                .isNotEqualTo(conLectura.version()); // no es la que tenía la cámara: tiene que recargar
    }

    @Test
    void recepcionVeElIngresoEnLosEventos() {
        long antes = eventos.desde(0).seq();
        Usuario socio = enrolado(socioAlDia());
        facial.ingreso(socio.getIdUsuario(), 0.8, null);
        EventosFaciales.Novedades novedades = eventos.desde(antes);
        assertThat(novedades.eventos()).anySatisfy(e -> {
            assertThat(e.tipo()).isEqualTo(EventosFaciales.INGRESO);
            assertThat(((CheckInResponse) e.datos()).getIdUsuario()).isEqualTo(socio.getIdUsuario());
        });
        // Recién abierta, la pantalla no recibe eventos viejos
        assertThat(eventos.desde(-1).eventos()).isEmpty();
    }

    @Test
    void soloElServicioDeLaCamaraUsaSuApiYSoloElPersonalVeLosEventos() throws Exception {
        String recepcion = token(usuario(Rol.RECEPCION));
        String ruta = DispositivoFacialFilter.RUTAS + "version";
        mvc.perform(get(ruta)).andExpect(status().isUnauthorized());
        mvc.perform(get(ruta).header(DispositivoFacialFilter.ENCABEZADO, "otro-token")).andExpect(status().isUnauthorized());
        mvc.perform(get(ruta).header("Authorization", recepcion)).andExpect(status().isUnauthorized());
        mvc.perform(get(ruta).header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").exists());

        mvc.perform(get("/api/facial/eventos").header(DispositivoFacialFilter.ENCABEZADO, TOKEN_CAMARA))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/facial/eventos").header("Authorization", token(socio())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/facial/eventos").header("Authorization", recepcion)).andExpect(status().isOk())
                .andExpect(jsonPath("$.habilitado").value(true));
    }
}
