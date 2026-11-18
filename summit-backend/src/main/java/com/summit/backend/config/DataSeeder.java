package com.summit.backend.config;

import com.summit.backend.model.Ejercicio;
import com.summit.backend.model.EstadoUsuario;
import com.summit.backend.model.GrupoMuscular;
import com.summit.backend.model.Plan;
import com.summit.backend.model.Rol;
import com.summit.backend.model.Usuario;
import com.summit.backend.repository.EjercicioRepository;
import com.summit.backend.repository.PlanRepository;
import com.summit.backend.repository.RutinaEjercicioRepository;
import com.summit.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Carga los datos mínimos para que el sistema sea usable en una instalación nueva.
 * Es idempotente: solo crea lo que falta y nunca modifica datos existentes.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DataSeeder implements ApplicationRunner {

    // De donde salían los GIF del catálogo base. Los ejercicios visibles ahora traen su video en el frontend
    // (/ejercicios/*.webm, servido por Caddy); los ocultos siguen con el GIF de fitcron.
    private static final String URL_CATALOGO_BASE = "https://fitcron.com/";
    private static final String VIDEOS_CATALOGO = "/ejercicios/";

    // Nombres corregidos en ejercicios_catalogo.csv: nombre anterior → nombre nuevo
    private static final Map<String, String> RENOMBRES = Map.of(
            "Buenos días con barra", "Buenos días con barra (Good Morning)",
            "Elevación de talones en máquina multipower o banca", "Elevación de talones en máquina Smith",
            "Abdominales capullo (Cocoons)", "Abdominales en ovillo (Cocoons)");

    private final UsuarioRepository usuarioRepository;
    private final PlanRepository planRepository;
    private final EjercicioRepository ejercicioRepository;
    private final RutinaEjercicioRepository rutinaEjercicioRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${summit.seed.admin.email}")
    private String adminEmail;

    @Value("${summit.seed.admin.password}")
    private String adminPassword;

    @Value("${summit.seed.admin.dni}")
    private String adminDni;

    @Override
    public void run(ApplicationArguments args) {
        crearAdminInicial();
        crearPlanesBase();
        crearEjerciciosBase();
    }

    /**
     * El registro público solo crea socios, así que sin este admin
     * no habría forma de entrar al panel en una base vacía.
     */
    private void crearAdminInicial() {
        if (usuarioRepository.existsByRol(Rol.ADMIN)) {
            return;
        }
        // Sin contraseña no se crea: el login la exige, así que ese admin no podría entrar nunca, y como ya
        // existiría, cargar ADMIN_PASSWORD después no lo arreglaría.
        if (adminPassword.isBlank()) {
            log.warn("No se creó el admin inicial: falta ADMIN_PASSWORD en application-local.properties (ver README)");
            return;
        }
        if (usuarioRepository.existsByEmail(adminEmail) || usuarioRepository.existsByDni(adminDni)) {
            log.warn("No se creó el admin inicial: el email {} o el DNI {} ya están en uso por otro usuario", adminEmail, adminDni);
            return;
        }

        usuarioRepository.save(Usuario.builder()
                .dni(adminDni)
                .nombreCompleto("Administrador")
                .email(adminEmail)
                .password(passwordEncoder.encode(adminPassword))
                .rol(Rol.ADMIN)
                .estado(EstadoUsuario.ACTIVO)
                // ADMIN_PASSWORD queda escrita en un archivo: al entrar por primera vez la tiene que cambiar
                .debeCambiarPassword(true)
                .build());
        log.warn("Se creó el admin inicial {} con la contraseña de summit.seed.admin.password: al entrar por primera vez pide cambiarla.", adminEmail);
    }

    /**
     * Planes de la tesis: Pase Libre, 3 veces por semana y 2 veces por semana.
     * Los precios son de referencia y se editan desde la gestión de planes.
     */
    private void crearPlanesBase() {
        crearPlanSiNoExiste("Pase Libre", "Acceso libre todos los días.", "90000", null);
        crearPlanSiNoExiste("3 veces por semana", "Hasta 3 días de acceso por semana.", "85000", 3);
        crearPlanSiNoExiste("2 veces por semana", "Hasta 2 días de acceso por semana.", "80000", 2);
    }

    private void crearPlanSiNoExiste(String nombre, String descripcion, String precio, Integer vecesPorSemana) {
        if (planRepository.existsByNombrePlan(nombre)) {
            return;
        }
        planRepository.save(Plan.builder()
                .nombrePlan(nombre)
                .descripcion(descripcion)
                .precioBase(new BigDecimal(precio))
                .duracionDias(30)
                .vecesPorSemana(vecesPorSemana)
                .activo(true)
                .build());
        log.info("Plan base creado: {}", nombre);
    }

    /**
     * Catálogo básico para el constructor de rutinas y el modelo anatómico.
     * Es idempotente por ejercicio: agrega los ejercicios base que falten en la base
     * y completa urlMedia / svgTargetId en los existentes si estaban vacíos.
     * Las contraindicaciones se cruzan con las patologías del certificado médico del socio.
     */
    public void crearEjerciciosBase() {
        List<Ejercicio> catalogo = cargarCatalogoDesdeCsv();
        if (catalogo.isEmpty()) {
            log.warn("No se encontraron ejercicios en ejercicios_catalogo.csv");
            return;
        }

        Map<String, Ejercicio> existentesPorNombre = new HashMap<>();
        for (Ejercicio e : ejercicioRepository.findAll()) {
            if (e.getNombre() != null) {
                existentesPorNombre.put(normalizarNombre(e.getNombre()), e);
            }
        }

        List<Ejercicio> aGuardar = new ArrayList<>();
        int creados = 0;
        int actualizados = 0;

        // Ejercicios del catálogo base que cambiaron de nombre: se renombran en la base (si no, quedaría el viejo y se
        // crearía otro con el nombre nuevo). Las rutinas que los usan siguen apuntando al mismo ejercicio.
        // También los que decían "tumbado" (de España): ahora "acostado", como se dice en Argentina
        // (solo si el nombre nuevo es del catálogo base: los ejercicios que cargó el gimnasio no se tocan)
        Set<String> nombresDelCatalogo = new HashSet<>();
        catalogo.forEach(base -> nombresDelCatalogo.add(normalizarNombre(base.getNombre())));
        Map<String, String> renombres = new HashMap<>(RENOMBRES);
        for (Ejercicio e : existentesPorNombre.values()) {
            String acostado = e.getNombre().replaceAll("\\btumbado\\b", "acostado").replaceAll("\\btumbada\\b", "acostada");
            if (!acostado.equals(e.getNombre()) && nombresDelCatalogo.contains(normalizarNombre(acostado))) {
                renombres.put(e.getNombre(), acostado);
            }
        }
        for (Map.Entry<String, String> renombre : renombres.entrySet()) {
            Ejercicio viejo = existentesPorNombre.get(normalizarNombre(renombre.getKey()));
            String claveNueva = normalizarNombre(renombre.getValue());
            if (viejo != null && !existentesPorNombre.containsKey(claveNueva)) {
                existentesPorNombre.remove(normalizarNombre(renombre.getKey()));
                viejo.setNombre(renombre.getValue());
                existentesPorNombre.put(claveNueva, viejo);
                aGuardar.add(viejo);
                actualizados++;
            }
        }

        for (Ejercicio base : catalogo) {
            String clave = normalizarNombre(base.getNombre());
            Ejercicio existente = existentesPorNombre.get(clave);
            if (existente == null) {
                base.setContraindicacionesCatalogo(listaDeEtiquetas(base.getPatologiasContraindicadas()));
                aGuardar.add(base);
                existentesPorNombre.put(clave, base);
                creados++;
            } else {
                boolean cambio = false;
                // Mismo ejercicio con otra escritura (mayúsculas o tildes): queda como en el catálogo base
                if (!existente.getNombre().equals(base.getNombre())) {
                    existente.setNombre(base.getNombre());
                    cambio = true;
                }
                if (existente.getDescripcion() != null) {
                    existente.setDescripcion(null);
                    cambio = true;
                }
                if (!Objects.equals(existente.getGrupoMuscular(), base.getGrupoMuscular()) && base.getGrupoMuscular() != null) {
                    existente.setGrupoMuscular(base.getGrupoMuscular());
                    cambio = true;
                }
                if (!Objects.equals(existente.getSvgTargetId(), base.getSvgTargetId()) && base.getSvgTargetId() != null) {
                    existente.setSvgTargetId(base.getSvgTargetId());
                    cambio = true;
                }
                // La demostración la pone el catálogo base, salvo que el gimnasio haya subido o elegido otra
                if (esMediaDelCatalogo(existente.getUrlMedia()) && base.getUrlMedia() != null) {
                    if (!Objects.equals(existente.getUrlMedia(), base.getUrlMedia())) {
                        existente.setUrlMedia(base.getUrlMedia());
                        cambio = true;
                    }
                }
                // Contraindicaciones: las decide el catálogo base (la revisión médica también QUITA etiquetas, por
                // ejemplo HOMBRO del Face Pull), respetando lo que el gimnasio agregó o sacó a mano
                String sincronizadas = sincronizarContraindicaciones(existente.getPatologiasContraindicadas(),
                        existente.getContraindicacionesCatalogo(), base.getPatologiasContraindicadas());
                if (!Objects.equals(sincronizadas, existente.getPatologiasContraindicadas())) {
                    existente.setPatologiasContraindicadas(sincronizadas);
                    cambio = true;
                }
                String delCatalogo = listaDeEtiquetas(base.getPatologiasContraindicadas());
                if (!Objects.equals(delCatalogo, existente.getContraindicacionesCatalogo())) {
                    existente.setContraindicacionesCatalogo(delCatalogo);
                    cambio = true;
                }
                // Visible u oculto lo decide siempre el catálogo base
                if (existente.isOculto() != base.isOculto()) {
                    existente.setOculto(base.isOculto());
                    cambio = true;
                }
                if (cambio) {
                    aGuardar.add(existente);
                    actualizados++;
                }
            }
        }

        // Los que salieron del catálogo base (por ejemplo el cardio) se ocultan en lugar de borrarse: las rutinas
        // que ya los usan siguen andando. Se reconocen porque traen el GIF del catálogo base (o el de la versión
        // anterior, en /gym-exercises/) y ya no figuran en él. Los que cargó el gimnasio no se tocan.
        Set<String> enCatalogo = new HashSet<>();
        for (Ejercicio base : catalogo) {
            enCatalogo.add(normalizarNombre(base.getNombre()));
        }
        for (Ejercicio e : existentesPorNombre.values()) {
            boolean delCatalogoAnterior = e.getUrlMedia() != null && !e.getUrlMedia().isBlank()
                    && esMediaDelCatalogo(e.getUrlMedia());
            if (!e.isOculto() && (delCatalogoAnterior || copiaConTildesRotas(e.getNombre(), enCatalogo))
                    && !enCatalogo.contains(normalizarNombre(e.getNombre()))) {
                e.setOculto(true);
                aGuardar.add(e);
                actualizados++;
            }
        }

        if (!aGuardar.isEmpty()) {
            try {
                ejercicioRepository.saveAll(aGuardar);
                log.info("Catálogo base de ejercicios sincronizado: {} nuevos, {} actualizados (total catálogo: {})",
                        creados, actualizados, catalogo.size());
            } catch (Exception ex) {
                log.warn("Guardado por lote falló ({}), sincronizando ejercicios individualmente...", ex.getMessage());
                int guardadosIndividuales = 0;
                for (Ejercicio item : aGuardar) {
                    try {
                        ejercicioRepository.save(item);
                        guardadosIndividuales++;
                    } catch (Exception itemEx) {
                        log.warn("No se pudo guardar el ejercicio '{}': {}", item.getNombre(), itemEx.getMessage());
                    }
                }
                log.info("Catálogo sincronizado individualmente: {} ejercicios guardados.", guardadosIndividuales);
            }
        }
    }

    /**
     * Una copia vieja de un ejercicio del catálogo guardada con mal juego de caracteres: las tildes quedaron como "?"
     * ("Jal?n al pecho en polea", "Extensi?n de tr?ceps en polea"). Se reconoce porque, tomando cada "?" como una
     * letra cualquiera, coincide con un ejercicio del catálogo.
     */
    static boolean copiaConTildesRotas(String nombre, Set<String> catalogoNormalizado) {
        if (nombre == null || !nombre.contains("?")) {
            return false;
        }
        String patron = Arrays.stream(normalizarNombre(nombre).split("\\?", -1))
                .map(java.util.regex.Pattern::quote).collect(java.util.stream.Collectors.joining("."));
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(patron);
        return catalogoNormalizado.stream().anyMatch(c -> p.matcher(c).matches());
    }

    /**
     * Las contraindicaciones de un ejercicio base después de sincronizar con el catálogo:
     * las del catálogo actual, menos las que el gimnasio sacó a mano, más las que el gimnasio agregó a mano.
     * Lo que hizo el gimnasio se reconoce comparando con lo que puso el catálogo la vez anterior
     * ({@code previasDelCatalogo}). Si no se sabe (ejercicios de antes de esta columna), manda el catálogo: así se
     * limpian etiquetas viejas que quedaron de versiones anteriores del catálogo.
     *
     * <p>Ejemplo: el catálogo pasa de "HOMBRO,CARDIACO" a "CARDIACO" y el gimnasio había agregado RODILLA →
     * "CARDIACO,RODILLA". Devuelve null si no queda ninguna; si el contenido no cambió, devuelve {@code actuales}
     * tal cual (para no guardar sin necesidad).</p>
     */
    static String sincronizarContraindicaciones(String actuales, String previasDelCatalogo, String delCatalogo) {
        Set<String> resultado = new java.util.LinkedHashSet<>(etiquetas(delCatalogo));
        if (previasDelCatalogo != null) {
            Set<String> enLaBase = etiquetas(actuales);
            Set<String> previas = etiquetas(previasDelCatalogo);
            Set<String> sacadasPorElGimnasio = new java.util.HashSet<>(previas);
            sacadasPorElGimnasio.removeAll(enLaBase);
            resultado.removeAll(sacadasPorElGimnasio);
            enLaBase.stream().filter(e -> !previas.contains(e)).forEach(resultado::add);
        }
        String nuevas = resultado.isEmpty() ? null : String.join(",", resultado);
        return Objects.equals(listaDeEtiquetas(actuales), nuevas) ? actuales : nuevas;
    }

    // " hombro, CARDIACO" → {HOMBRO, CARDIACO} (en orden, sin repetir, en mayúsculas)
    private static Set<String> etiquetas(String lista) {
        Set<String> todas = new java.util.LinkedHashSet<>();
        if (lista != null) {
            for (String c : lista.split(",")) {
                if (!c.isBlank()) {
                    todas.add(c.strip().toUpperCase(Locale.ROOT));
                }
            }
        }
        return todas;
    }

    // La lista en su forma guardada ("HOMBRO,CARDIACO"), o null si está vacía
    private static String listaDeEtiquetas(String lista) {
        Set<String> todas = etiquetas(lista);
        return todas.isEmpty() ? null : String.join(",", todas);
    }

    private static String normalizarNombre(String texto) {
        if (texto == null) return "";
        return Normalizer.normalize(texto.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT);
    }

    private List<Ejercicio> cargarCatalogoDesdeCsv() {
        List<Ejercicio> lista = new ArrayList<>();
        ClassPathResource resource = new ClassPathResource("ejercicios_catalogo.csv");
        if (!resource.exists()) {
            return lista;
        }
        try (BufferedReader br = new BufferedReader(new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String linea = br.readLine(); // encabezado
            while ((linea = br.readLine()) != null) {
                if (linea.isBlank()) continue;
                List<String> cols = parseCsvLine(linea);
                if (cols.size() < 5) continue;
                String nombre = cols.get(0).trim();
                GrupoMuscular grupo = GrupoMuscular.valueOf(cols.get(1).trim().toUpperCase(Locale.ROOT));
                String svgTargetId = cols.get(2).trim().isEmpty() ? null : cols.get(2).trim();
                String patologias = cols.get(3).trim().isEmpty() ? null : cols.get(3).trim();
                String urlMedia = cols.get(4).trim().isEmpty() ? null : cols.get(4).trim();
                Ejercicio e = ejercicio(nombre, grupo, svgTargetId, patologias, null, urlMedia);
                // Columna "oculto": true = no se lista (quedan visibles los más usados de cada músculo)
                e.setOculto(cols.size() > 5 && Boolean.parseBoolean(cols.get(5).trim()));
                lista.add(e);
            }
        } catch (Exception ex) {
            log.error("Error al leer ejercicios_catalogo.csv", ex);
        }
        return lista;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cur.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    result.add(cur.toString());
                    cur.setLength(0);
                } else {
                    cur.append(c);
                }
            }
        }
        result.add(cur.toString());
        return result;
    }

    private static Ejercicio ejercicio(String nombre, GrupoMuscular grupo, String svgTargetId,
                                       String contraindicaciones, String descripcion, String urlMedia) {
        return Ejercicio.builder()
                .nombre(nombre)
                .grupoMuscular(grupo)
                .svgTargetId(svgTargetId)
                .patologiasContraindicadas(contraindicaciones)
                .descripcion(descripcion)
                .urlMedia(urlMedia)
                .build();
    }

    // Sin demostración, o con una del catálogo base (actual o de una versión anterior): la puede reemplazar el catálogo
    static boolean esMediaDelCatalogo(String url) {
        return url == null || url.isBlank() || url.startsWith(URL_CATALOGO_BASE) || url.startsWith(VIDEOS_CATALOGO)
                || url.startsWith("/gym-exercises/");
    }
}
