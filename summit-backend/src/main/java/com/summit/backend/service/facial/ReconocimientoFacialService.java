package com.summit.backend.service.facial;

import com.summit.backend.dto.CheckInResponse;
import com.summit.backend.model.*;
import com.summit.backend.repository.ConsentimientoBiometricoRepository;
import com.summit.backend.repository.LogAsistenciaRepository;
import com.summit.backend.repository.PlantillaFacialRepository;
import com.summit.backend.repository.UsuarioRepository;
import com.summit.backend.service.AsistenciaService;
import com.summit.backend.service.AvisosIngreso;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Ingreso por reconocimiento facial. El reconocimiento corre en summit-facial (Python, en la misma PC): carga los
 * vectores de todos los enrolados, mira la cámara y, cuando reconoce a alguien, avisa acá. El backend no decide quién
 * es: si es un socio aplica las mismas reglas de ingreso que con el DNI (AsistenciaService) y registra el intento; si es
 * un profesor, su paso es la entrada o la salida de su turno, también como con el DNI (AsistenciaPersonalService). La
 * ficha le aparece a recepción (EventosFaciales).
 *
 * <p>Entran por la cara los socios y los profesores. Recepción y los administradores marcan con el DNI: están siempre
 * delante de la cámara. El alta y el borrado de un socio los hace recepción; los de un profesor, solo el administrador,
 * porque con la cara marca sus horas de trabajo.</p>
 *
 * <p>Datos biométricos (Ley 25.326): solo vectores (no fotos), cifrados, de personas con consentimiento por escrito, y se
 * borran al retirar el consentimiento o al darse de baja. Queda registrado quién hizo el alta y quién los borró
 * (ConsentimientoBiometrico).</p>
 */
@Service
@RequiredArgsConstructor
public class ReconocimientoFacialService {

    private static final Logger log = LoggerFactory.getLogger(ReconocimientoFacialService.class);

    /** Capturas del alta: summit-facial manda 5; se aceptan de 1 a 10. */
    public static final int MAX_CAPTURAS_ALTA = 10;

    private final PlantillaFacialRepository plantillaRepository;
    private final UsuarioRepository usuarioRepository;
    private final ConsentimientoBiometricoRepository consentimientoRepository;
    private final LogAsistenciaRepository logAsistenciaRepository;
    private final AsistenciaService asistenciaService;
    private final CifradoFacial cifrado;
    private final ConfiguracionFacial configuracion;
    private final EventosFaciales eventos;
    private final PedidosCamara pedidos;
    private final ArranqueCamara arranque;
    private final AvisosIngreso avisos;
    private final com.summit.backend.service.FotoSocioService fotoSocioService;
    private final TransactionTemplate transacciones;

    public record PlantillaDTO(String tipo, String vector) {}

    public record SocioPlantillasDTO(Long idUsuario, String nombre, List<PlantillaDTO> plantillas) {}

    public record GaleriaDTO(String version, int recientesMax, List<SocioPlantillasDTO> socios) {}

    public record AltaDTO(Long idUsuario, String nombre, int capturas, String version) {}

    /**
     * versionAntes y version: la de la galería antes y después de este ingreso. La cámara adopta la nueva solo si tenía la
     * de antes; si no, en el medio cambió otra cosa (un alta, una baja, un ingreso anulado) y la tiene que recargar.
     */
    public record IngresoFacialDTO(CheckInResponse ficha, boolean guardadaEnGaleria, String versionAntes,
                                   String version) {}

    /**
     * Alta facial o nuevo enrolamiento de un socio desde la PC de la cámara (enrolar.py): reemplaza todos sus vectores
     * (también las lecturas recientes) por las capturas nuevas y registra el consentimiento. El alta de un profesor no se
     * hace por acá: la pide el administrador desde el panel (pedirAlta).
     */
    @Transactional
    public AltaDTO enrolar(String dni, List<String> vectores, boolean consentimiento) {
        if (!consentimiento) {
            throw new IllegalArgumentException("Falta el consentimiento por escrito del socio para el ingreso facial");
        }
        Usuario socio = usuarioRepository.findByDni(dni == null ? "" : dni.trim())
                .orElseThrow(() -> new NoSuchElementException("No se encontró ningún socio con DNI " + dni));
        if (socio.getRol() == Rol.PROFESOR) {
            throw new IllegalStateException("El alta facial de un profesor la hace el administrador desde el panel "
                    + "(Gestión de personal > Equipo)");
        }
        return guardarAlta(socio, vectores, null);
    }

    private static void validarParaEnrolar(Usuario persona) {
        if (persona.getRol() != Rol.SOCIO && persona.getRol() != Rol.PROFESOR) {
            throw new IllegalStateException("El ingreso facial es para los socios y los profesores: el resto del personal "
                    + "marca con el DNI");
        }
        if (persona.getEstado() == EstadoUsuario.CANCELADO) {
            throw new IllegalStateException(persona.getNombreCompleto() + " está dado de baja");
        }
        if (persona.getRol() == Rol.PROFESOR && persona.getEstado() != EstadoUsuario.ACTIVO) {
            throw new IllegalStateException(persona.getNombreCompleto() + " tiene la cuenta desactivada");
        }
    }

    // Quién hace el alta o el borrado. Los de un profesor son solo del administrador: con la cara marca sus horas
    private Usuario operador(Usuario persona, String emailQuien) {
        Usuario quien = emailQuien == null ? null : usuarioRepository.findByEmail(emailQuien).orElse(null);
        if (persona.getRol() != Rol.SOCIO && (quien == null || quien.getRol() != Rol.ADMIN)) {
            throw new AccessDeniedException("Los datos faciales de un profesor los maneja el administrador");
        }
        return quien;
    }

    private AltaDTO guardarAlta(Usuario socio, List<String> vectores, Usuario registradoPor) {
        validarParaEnrolar(socio);
        if (vectores == null || vectores.isEmpty() || vectores.size() > MAX_CAPTURAS_ALTA) {
            throw new IllegalArgumentException("El alta necesita entre 1 y " + MAX_CAPTURAS_ALTA + " capturas");
        }
        List<byte[]> leidos = vectores.stream().map(CifradoFacial::leerVector).toList();

        plantillaRepository.borrarDelSocio(socio.getIdUsuario());
        for (byte[] vector : leidos) {
            plantillaRepository.save(PlantillaFacial.builder()
                    .usuario(socio)
                    .tipo(TipoPlantillaFacial.ALTA)
                    .vectorCifrado(cifrado.cifrar(vector, socio.getIdUsuario()))
                    .build());
        }
        consentimientoRepository.save(ConsentimientoBiometrico.builder()
                .usuario(socio)
                .fecha(LocalDateTime.now())
                .registradoPor(registradoPor)
                .build());
        return new AltaDTO(socio.getIdUsuario(), socio.getNombreCompleto(), leidos.size(), version());
    }

    /** Todos los vectores, descifrados y agrupados por persona: es lo que el servicio de la cámara tiene en memoria. */
    @Transactional(readOnly = true)
    public GaleriaDTO galeria() {
        Map<Long, SocioPlantillasDTO> porSocio = new LinkedHashMap<>();
        for (PlantillaFacial p : plantillaRepository.findAllByOrderByUsuarioIdUsuarioAscIdPlantillaAsc()) {
            Usuario socio = p.getUsuario();
            porSocio.computeIfAbsent(socio.getIdUsuario(),
                            id -> new SocioPlantillasDTO(id, socio.getNombreCompleto(), new ArrayList<>()))
                    .plantillas()
                    .add(new PlantillaDTO(p.getTipo().name(),
                            CifradoFacial.base64(cifrado.descifrar(p.getVectorCifrado(), socio.getIdUsuario()))));
        }
        return new GaleriaDTO(version(), configuracion.recientesMax(), List.copyOf(porSocio.values()));
    }

    /** Cambia con cualquier alta, baja o lectura nueva. */
    @Transactional(readOnly = true)
    public String version() {
        Object[] fila = plantillaRepository.cantidadYUltimoId().get(0);
        return fila[0] + "-" + fila[1];
    }

    /**
     * La cámara reconoció a alguien. Socio: se aplican las reglas de ingreso y se registra el intento. Profesor: su paso es
     * la entrada o la salida de su turno. La ficha aparece en recepción. Si la lectura no dejó dudas (lo decide
     * summit-facial), se guarda como reciente y, si ya había {@code recientes-max}, se borra la más vieja. Las del alta no
     * se tocan acá: las renueva despacio RenovacionAlta, una vez por día.
     *
     * <p>Sin una transacción que abarque todo, a propósito: el panel se avisa recién con el ingreso ya guardado (si no,
     * pediría la actividad antes de que esté), el paso de un profesor se guarda dentro de su propio candado
     * (AsistenciaPersonalService) y que falle guardar la lectura no puede anular el ingreso.</p>
     */
    public IngresoFacialDTO ingreso(Long idUsuario, double puntaje, String vectorReciente) {
        if (!Double.isFinite(puntaje) || puntaje < -1 || puntaje > 1) {
            throw new IllegalArgumentException("Puntaje inválido");
        }
        Usuario socio = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new NoSuchElementException("No existe el socio " + idUsuario));
        if (!plantillaRepository.existsByUsuarioIdUsuario(idUsuario)) {
            // Se le borraron los datos faciales mientras la cámara todavía los tenía cargados
            throw new IllegalStateException(socio.getNombreCompleto() + " no tiene ingreso facial");
        }
        byte[] reciente = vectorReciente == null ? null : CifradoFacial.leerVector(vectorReciente);

        CheckInResponse ficha = asistenciaService.verificarAccesoFacial(socio, puntaje);
        // Un profesor que sigue enfrente (o volvió enseguida): no se registró nada, y tampoco se avisa ni se aprende
        boolean nuevo = !ficha.isFichadaRepetida();
        IngresoFacialDTO resultado = conLectura(socio, ficha, puntaje, nuevo ? reciente : null);
        if (nuevo) {
            eventos.publicar(EventosFaciales.INGRESO, ficha);
            avisos.publicar(ficha);
        }
        return resultado;
    }

    private IngresoFacialDTO conLectura(Usuario persona, CheckInResponse ficha, double puntaje, byte[] reciente) {
        if (reciente != null && configuracion.recientesMax() > 0) {
            try {
                return transacciones.execute(estado -> {
                    String antes = version();
                    guardarReciente(persona, ficha.getIdLog(), puntaje, reciente);
                    return new IngresoFacialDTO(ficha, true, antes, version());
                });
            } catch (RuntimeException e) {
                log.warn("No se pudo guardar la lectura facial del ingreso {} (el ingreso quedó registrado)",
                        ficha.getIdLog(), e);
            }
        }
        String actual = version();
        return new IngresoFacialDTO(ficha, false, actual, actual);
    }

    private void guardarReciente(Usuario persona, Long idLog, double puntaje, byte[] vector) {
        Long idUsuario = persona.getIdUsuario();
        plantillaRepository.save(PlantillaFacial.builder()
                .usuario(persona)
                .tipo(TipoPlantillaFacial.RECIENTE)
                .vectorCifrado(cifrado.cifrar(vector, idUsuario))
                .puntaje(puntaje)
                .log(logAsistenciaRepository.getReferenceById(idLog))
                .build());
        List<PlantillaFacial> recientes = plantillaRepository
                .findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(idUsuario, TipoPlantillaFacial.RECIENTE);
        int sobran = recientes.size() - configuracion.recientesMax();
        if (sobran > 0) {
            plantillaRepository.deleteAll(recientes.subList(0, sobran));
        }
    }

    // ---- Desde el panel: estado de la persona y pedidos a la cámara (alta facial y foto) ----

    /**
     * Si se le puede pedir un alta a la cámara ahora, sin mirar a ninguna persona: la pantalla "Nuevo socio" lo pregunta
     * antes de que el socio exista. habilitado: el ingreso facial está prendido en este gimnasio. camaraDisponible y
     * motivoSinCamara: como en {@link EstadoSocioDTO}. camaraApagada: recepción la apagó con el botón (para el alta se
     * prende sola).
     */
    public record DisponibilidadDTO(boolean habilitado, boolean camaraDisponible, boolean camaraApagada,
                                    String motivoSinCamara) {}

    public DisponibilidadDTO disponibilidad() {
        boolean habilitado = configuracion.habilitado();
        String motivo = habilitado ? motivoSinCamara(eventos.estado()) : null;
        return new DisponibilidadDTO(habilitado, habilitado && motivo == null, !eventos.encendida(), motivo);
    }

    /**
     * camaraDisponible: se le puede pedir el alta a la cámara (si no, motivoSinCamara dice por qué). camaraApagada:
     * recepción la apagó con el botón; para el alta se prende sola y después se vuelve a apagar.
     */
    public record EstadoSocioDTO(boolean habilitado, boolean camaraDisponible, boolean camaraApagada,
                                 String motivoSinCamara, boolean enrolado, long capturasAlta, long recientes,
                                 LocalDateTime consentimiento, String consentimientoRegistradoPor,
                                 boolean altaDesactualizada, long capturasRenovadas, LocalDateTime ultimaRenovacion) {}

    /**
     * Lo que muestra "Ingreso facial" en la ficha del socio o en el equipo (profesores). altaDesactualizada: tiene un alta, pero del reconocedor
     * anterior (antes de la V7, solo SFace): la cámara no la usa y hay que rehacerla. En ese caso enrolado es false.
     * capturasRenovadas y ultimaRenovacion: cuántas capturas del alta salieron de lecturas (RenovacionAlta) y cuándo fue
     * la última.
     */
    @Transactional(readOnly = true)
    public EstadoSocioDTO estadoSocio(Long idUsuario) {
        List<PlantillaFacial> deAlta = plantillaRepository.findByUsuarioIdUsuarioAndTipoOrderByIdPlantillaAsc(
                idUsuario, TipoPlantillaFacial.ALTA);
        List<PlantillaFacial> vigentes = deAlta.stream().filter(p -> CifradoFacial.vigente(p.getVectorCifrado())).toList();
        long altas = vigentes.size();
        boolean desactualizada = altas == 0 && !deAlta.isEmpty();
        List<PlantillaFacial> renovadas = vigentes.stream().filter(PlantillaFacial::isRenovada).toList();
        LocalDateTime ultimaRenovacion = renovadas.stream().map(PlantillaFacial::getFechaCreacion)
                .max(java.util.Comparator.naturalOrder()).orElse(null);
        long recientes = plantillaRepository.countByUsuarioIdUsuarioAndTipo(idUsuario, TipoPlantillaFacial.RECIENTE);
        ConsentimientoBiometrico consentimiento = consentimientoRepository
                .findFirstByUsuarioIdUsuarioAndFechaRetiroIsNullOrderByIdConsentimientoDesc(idUsuario).orElse(null);
        DisponibilidadDTO camara = disponibilidad();
        return new EstadoSocioDTO(camara.habilitado(), camara.camaraDisponible(), camara.camaraApagada(),
                camara.motivoSinCamara(), altas > 0, altas, recientes,
                consentimiento == null ? null : consentimiento.getFecha(),
                consentimiento == null || consentimiento.getRegistradoPor() == null ? null
                        : consentimiento.getRegistradoPor().getNombreCompleto(),
                desactualizada, renovadas.size(), ultimaRenovacion);
    }

    /**
     * Por qué no se le puede pedir un alta a la cámara ahora, o null si se puede. Apagada con el botón sí se puede: el
     * servicio la prende solo para el alta. Si el programa de la cámara no está corriendo y el backend sabe abrirlo
     * (ArranqueCamara), también: lo abre al pedir el alta.
     */
    private String motivoSinCamara(EventosFaciales.EstadoCamara camara) {
        return switch (camara.boton()) {
            case PRENDIDA, APAGADA, APAGANDO, ALTA -> camara.conectada() || arranque.configurado() ? null : SIN_PROGRAMA;
            case SIN_SERVICIO -> arranque.configurado() ? null : SIN_PROGRAMA;
            case PRESTADA -> "La cámara de recepción está en uso para sacar una foto: esperá a que cierren esa ventana";
            case PRENDIENDO -> "La cámara de recepción se está prendiendo: probá de nuevo en unos segundos";
            case SIN_CAMARA -> "La cámara de recepción no responde: revisá que esté enchufada y que no la esté usando "
                    + "otro programa";
            case FALLA -> "El reconocimiento facial está fallando: reiniciá el programa de la cámara";
        };
    }

    private static final String SIN_PROGRAMA = "La cámara de recepción no está conectada: abrí el servicio de la "
            + "cámara (summit-facial)";

    public record CamaraDTO(EventosFaciales.EstadoCamara camara, String aviso) {}

    // Lo que dura un préstamo de la cámara para una foto: la ventana de la foto lo renueva cada 20 segundos mientras
    // está abierta. Si el navegador se cierra sin devolverla, el reconocimiento la vuelve a tomar solo
    private static final java.time.Duration PRESTAMO_FOTO = java.time.Duration.ofSeconds(60);

    /**
     * La ventana "Foto del socio" del panel pide la cámara: el servicio la suelta (deja de reconocer un momento) y el
     * navegador la abre, así recepción ve la cámara en vivo y saca la foto cuando la cara se ve bien. Se llama de nuevo
     * para renovar el préstamo. No se puede en medio de un alta facial.
     */
    public CamaraDTO prestarCamara() {
        if (!configuracion.habilitado()) {
            throw new IllegalStateException("El reconocimiento facial está apagado en este gimnasio");
        }
        if (!eventos.prestada() && pedidos.hayActivo()) {
            throw new IllegalStateException("La cámara de recepción está haciendo un alta facial: esperá a que termine");
        }
        eventos.prestar(PRESTAMO_FOTO);
        return new CamaraDTO(eventos.estado(), null);
    }

    /** Se cerró la ventana de la foto: el reconocimiento vuelve a tomar la cámara. */
    public void devolverCamara() {
        eventos.devolver();
    }

    /**
     * El botón de la cámara en recepción. Apagar: el servicio suelta la cámara (otro programa la puede usar) y deja de
     * reconocer; un alta en curso se cancela. Prender: la vuelve a abrir. Si el programa de la cámara no está corriendo,
     * se lo abre (ArranqueCamara: en el gimnasio, con la tarea de Windows; en desarrollo, directamente); si no está
     * configurado cómo, aviso dice qué hacer.
     */
    public CamaraDTO encenderCamara(boolean encender) {
        if (!configuracion.habilitado()) {
            throw new IllegalStateException("El reconocimiento facial está apagado en este gimnasio");
        }
        eventos.encender(encender);
        String aviso = null;
        if (!encender) {
            pedidos.cancelarActivo("Se apagó la cámara");
        } else if (!eventos.estado().conectada() && !eventos.arrancadoHacePoco()) {
            if (arranque.configurado()) {
                String problema = arranque.arrancar();
                if (problema == null) {
                    eventos.arrancado();
                } else {
                    aviso = "No se pudo abrir el programa de la cámara: " + problema;
                }
            } else {
                aviso = "El programa de la cámara (summit-facial) no está corriendo. En el gimnasio arranca solo al "
                        + "iniciar sesión en Windows (tarea \"SUMMIT - Camara\")";
            }
        }
        return new CamaraDTO(eventos.estado(), aviso);
    }

    /**
     * Se pide el alta facial (o volver a enrolar) de un socio (recepción) o de un profesor (solo el administrador): el
     * servicio de la cámara la hace y la devuelve con {@link #completarAlta}. El consentimiento por escrito es obligatorio.
     * usarComoFoto: la mejor captura de frente queda además como foto del socio (la que ve recepción en cada ingreso); el
     * personal no tiene foto.
     *
     * @param emailQuien quien lo pide: queda registrado con el consentimiento
     *
     * <p>Con la cámara apagada desde el botón también se puede: el servicio la prende solo para el alta y después la
     * vuelve a soltar (el reconocimiento sigue apagado). Si el programa de la cámara está cerrado y el backend sabe
     * abrirlo, lo abre.</p>
     */
    @Transactional(readOnly = true)
    public PedidosCamara.PedidoDTO pedirAlta(Long idUsuario, boolean consentimiento, boolean usarComoFoto,
                                             String emailQuien) {
        if (!consentimiento) {
            throw new IllegalArgumentException("Falta el consentimiento por escrito para el ingreso facial. Sin él no se "
                    + "lo enrola: sigue con el DNI");
        }
        Usuario persona = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new NoSuchElementException("No existe el usuario " + idUsuario));
        validarParaEnrolar(persona);
        Usuario quien = operador(persona, emailQuien);
        EventosFaciales.EstadoCamara camara = exigirCamara();
        PedidosCamara.PedidoDTO pedido = pedidos.crear(PedidosCamara.Tipo.ALTA, idUsuario, persona.getNombreCompleto(),
                usarComoFoto && persona.getRol() == Rol.SOCIO, quien == null ? null : quien.getIdUsuario());
        if (!camara.conectada()) {
            abrirProgramaParaElAlta(pedido.id());
        }
        return pedido;
    }

    private EventosFaciales.EstadoCamara exigirCamara() {
        if (!configuracion.habilitado()) {
            throw new IllegalStateException("El reconocimiento facial está apagado en este gimnasio");
        }
        EventosFaciales.EstadoCamara camara = eventos.estado();
        String motivo = motivoSinCamara(camara);
        if (motivo != null) {
            throw new IllegalStateException(motivo);
        }
        return camara;
    }

    // El programa de la cámara está cerrado: se lo abre y el alta queda esperando a que arranque (unos segundos)
    private void abrirProgramaParaElAlta(String idPedido) {
        if (eventos.arrancadoHacePoco()) {
            return;
        }
        String problema = arranque.arrancar();
        if (problema != null) {
            pedidos.cancelar(idPedido);
            throw new IllegalStateException("No se pudo abrir el programa de la cámara: " + problema);
        }
        eventos.arrancado();
    }

    /** Otra persona ya enrolada cuya cara se parece a la del alta (lo calcula summit-facial). */
    public record ParecidoDTO(Long idUsuario, Double similitud) {}

    /**
     * El servicio de la cámara terminó un alta: se guardan los vectores (y la foto, si recepción la pidió). Si la cara se
     * parece a la de otros ya enrolados, el resultado lleva un aviso. El pedido se da por terminado recién con todo
     * guardado: el panel vuelve a leer la ficha en ese momento.
     */
    public void completarAlta(String idPedido, List<String> vectores, String fotoBase64, List<ParecidoDTO> parecidos) {
        if (pedidos.tipo(idPedido) != PedidosCamara.Tipo.ALTA) {
            throw new IllegalStateException("Ese pedido no es un alta facial");
        }
        Long idUsuario = pedidos.idUsuario(idPedido);
        Long idQuien = pedidos.idQuien(idPedido);
        boolean conFoto = pedidos.usarComoFoto(idPedido) && fotoBase64 != null;
        AltaDTO alta = transacciones.execute(estado -> {
            Usuario persona = usuarioRepository.findById(idUsuario)
                    .orElseThrow(() -> new NoSuchElementException("No existe el usuario " + idUsuario));
            Usuario quien = idQuien == null ? null : usuarioRepository.findById(idQuien).orElse(null);
            AltaDTO guardada = guardarAlta(persona, vectores, quien);
            if (conFoto) {
                fotoSocioService.guardar(idUsuario, leerFoto(fotoBase64));
            }
            return guardada;
        });
        pedidos.terminar(idPedido, "Listo: " + alta.nombre() + " quedó enrolado con " + alta.capturas()
                + " capturas de frente" + (conFoto ? " y con foto nueva" : ""), avisoDeParecidos(idUsuario, parecidos),
                conFoto);
    }

    private static final int MAX_PARECIDOS = 3;

    // Null si no se parece a nadie
    private String avisoDeParecidos(Long idUsuario, List<ParecidoDTO> parecidos) {
        if (parecidos == null) {
            return null;
        }
        List<String> nombres = new ArrayList<>();
        for (ParecidoDTO p : parecidos) {
            if (nombres.size() == MAX_PARECIDOS || p == null || p.idUsuario() == null || p.similitud() == null
                    || p.idUsuario().equals(idUsuario)) {
                continue;
            }
            usuarioRepository.findById(p.idUsuario()).ifPresent(otro -> nombres.add(otro.getNombreCompleto()
                    + String.format(Locale.forLanguageTag("es-AR"), " (parecido %.2f)", p.similitud())));
        }
        return nombres.isEmpty() ? null : "La cara se parece a la de " + String.join(", ", nombres) + ". Si es la misma "
                + "persona con dos cuentas, la cámara no va a reconocer a ninguna de las dos. Si son personas distintas, "
                + "probá que las distinga bien.";
    }

    private static final int MAX_BYTES_FOTO = 3 * 1024 * 1024;

    private static byte[] leerFoto(String base64) {
        if (base64 == null || base64.length() > MAX_BYTES_FOTO * 4 / 3 + 4) {
            throw new IllegalArgumentException("La foto falta o es demasiado grande");
        }
        try {
            return java.util.Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("La foto no es base64 válido");
        }
    }

    /**
     * Borra todos los vectores de la persona: retiró el consentimiento o se dio de baja. El consentimiento queda como
     * retirado (fecha y quién), sin ningún dato de la cara. Devuelve cuántos vectores se borraron.
     */
    @Transactional
    public int borrarDatosFaciales(Long idUsuario, String emailQuien) {
        Usuario persona = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new NoSuchElementException("No existe el usuario " + idUsuario));
        Usuario quien = operador(persona, emailQuien);
        int borrados = plantillaRepository.borrarDelSocio(idUsuario);
        consentimientoRepository.findByUsuarioIdUsuarioAndFechaRetiroIsNull(idUsuario).forEach(c -> {
            c.setFechaRetiro(LocalDateTime.now());
            c.setRetiradoPor(quien);
            consentimientoRepository.save(c);
        });
        return borrados;
    }
}
