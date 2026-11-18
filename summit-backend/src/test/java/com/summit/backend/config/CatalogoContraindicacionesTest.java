package com.summit.backend.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contraindicaciones del catálogo base que no se pueden perder: son las que hacen que el constructor de rutinas avise
 * antes de indicarle a un socio un ejercicio que carga una zona lesionada. Ya pasó que una edición del catálogo sacó
 * LUMBAR de la extensión lumbar y HOMBRO de las flexiones de brazos: con este test, sacarlas hace fallar la compilación
 * de pruebas y hay que decidirlo a propósito (cambiando también este archivo).
 */
class CatalogoContraindicacionesTest {

    // Ejercicio → etiquetas que tiene que tener sí o sí (puede tener más)
    private static final Map<String, List<String>> MINIMAS = new LinkedHashMap<>();

    static {
        // Columna
        MINIMAS.put("Extensión lumbar sentado en máquina", List.of("LUMBAR"));
        MINIMAS.put("Flexión lateral de tronco con mancuerna", List.of("LUMBAR", "HERNIA"));
        MINIMAS.put("Leñador diagonal en polea (Woodchopper)", List.of("LUMBAR", "HERNIA"));
        MINIMAS.put("Elevación de gemelos tipo burro en máquina", List.of("LUMBAR"));
        MINIMAS.put("Remo con barra", List.of("LUMBAR", "HERNIA"));
        MINIMAS.put("Peso muerto con barra", List.of("LUMBAR", "HERNIA"));
        MINIMAS.put("Peso muerto rumano", List.of("LUMBAR", "HERNIA"));
        MINIMAS.put("Sentadilla con barra", List.of("LUMBAR", "RODILLA", "CERVICAL"));
        MINIMAS.put("Crunch abdominal", List.of("LUMBAR", "HERNIA"));
        MINIMAS.put("Press militar con barra", List.of("HOMBRO", "CERVICAL", "LUMBAR"));
        MINIMAS.put("Press militar de pie con mancuernas", List.of("HOMBRO", "CERVICAL", "LUMBAR"));
        // Hombro
        MINIMAS.put("Flexiones de brazos (Push-ups)", List.of("HOMBRO"));
        MINIMAS.put("Flexiones de brazos declinadas", List.of("HOMBRO"));
        MINIMAS.put("Flexiones diamante", List.of("HOMBRO"));
        MINIMAS.put("Press francés con barra", List.of("HOMBRO"));
        MINIMAS.put("Extensión de tríceps sentado a dos manos con mancuerna", List.of("HOMBRO"));
        MINIMAS.put("Extensión de tríceps sobre la cabeza con cuerda en polea alta", List.of("HOMBRO"));
        MINIMAS.put("Remo Kayak en polea alta (Thibaudeau Kayak Row)", List.of("HOMBRO"));
        MINIMAS.put("Elevaciones laterales con mancuernas", List.of("HOMBRO"));
        MINIMAS.put("Dominadas", List.of("HOMBRO"));
    }

    // nombre → etiquetas, del CSV que carga el backend
    private static Map<String, Set<String>> catalogoDelBackend() throws IOException {
        Map<String, Set<String>> catalogo = new HashMap<>();
        try (InputStream in = CatalogoContraindicacionesTest.class.getResourceAsStream("/ejercicios_catalogo.csv")) {
            assertThat(in).as("ejercicios_catalogo.csv").isNotNull();
            String[] lineas = new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R");
            for (int i = 1; i < lineas.length; i++) {
                List<String> campos = camposCsv(lineas[i]);
                if (campos.size() >= 4) {
                    catalogo.put(campos.get(0), etiquetas(campos.get(3)));
                }
            }
        }
        return catalogo;
    }

    private static Set<String> etiquetas(String lista) {
        Set<String> todas = new TreeSet<>();
        Arrays.stream(lista.split(",")).map(String::strip).filter(e -> !e.isEmpty()).forEach(todas::add);
        return todas;
    }

    // Una línea de CSV con campos entre comillas (las etiquetas llevan comas)
    private static List<String> camposCsv(String linea) {
        List<String> campos = new ArrayList<>();
        StringBuilder campo = new StringBuilder();
        boolean entreComillas = false;
        for (int i = 0; i < linea.length(); i++) {
            char c = linea.charAt(i);
            if (c == '"') {
                if (entreComillas && i + 1 < linea.length() && linea.charAt(i + 1) == '"') {
                    campo.append('"');
                    i++;
                } else {
                    entreComillas = !entreComillas;
                }
            } else if (c == ',' && !entreComillas) {
                campos.add(campo.toString());
                campo.setLength(0);
            } else {
                campo.append(c);
            }
        }
        campos.add(campo.toString());
        return campos;
    }

    @Test
    void losEjerciciosQueCarganLaColumnaOElHombroLoAvisan() throws IOException {
        Map<String, Set<String>> catalogo = catalogoDelBackend();
        List<String> faltan = new ArrayList<>();
        MINIMAS.forEach((ejercicio, minimas) -> {
            Set<String> tiene = catalogo.get(ejercicio);
            if (tiene == null) {
                faltan.add(ejercicio + ": no está en el catálogo (si cambió de nombre, actualizá este test)");
            } else if (!tiene.containsAll(minimas)) {
                faltan.add(ejercicio + ": tiene " + tiene + " y le faltan " + minimas.stream().filter(m -> !tiene.contains(m)).toList());
            }
        });
        assertThat(faltan).as("contraindicaciones de seguridad que faltan en ejercicios_catalogo.csv").isEmpty();
    }

    @Test
    void elAsmaNoContraindicaNingunEjercicio() throws IOException {
        // El asma no impide la musculación: es un aviso para el profesor (ZonasDelCuerpo.aviso), no un ejercicio en rojo
        List<String> conAsma = catalogoDelBackend().entrySet().stream()
                .filter(e -> e.getValue().contains("ASMA")).map(Map.Entry::getKey).sorted().toList();
        assertThat(conAsma).as("ejercicios con ASMA como contraindicación").isEmpty();
    }

    @Test
    void elCatalogoDelPanelDiceLoMismoQueElDelBackend() throws IOException {
        // El panel trae su copia (catalogoEjercicios.json): si difiere, el profesor ve otras contraindicaciones
        Path json = Path.of("..", "summit-frontend", "src", "data", "catalogoEjercicios.json");
        if (!Files.exists(json)) {
            return;   // el backend compilado sin el frontend al lado
        }
        String texto = Files.readString(json, StandardCharsets.UTF_8);
        Map<String, Set<String>> delPanel = new HashMap<>();
        Matcher m = Pattern.compile("\"nombre\":\\s*\"((?:[^\"\\\\]|\\\\.)*)\"[^}]*?\"patologiasContraindicadas\":\\s*(null|\"([^\"]*)\")")
                .matcher(texto);
        while (m.find()) {
            delPanel.put(m.group(1).replace("\\\"", "\""), etiquetas(m.group(3) == null ? "" : m.group(3)));
        }
        Map<String, Set<String>> delBackend = catalogoDelBackend();
        List<String> distintos = new ArrayList<>();
        MINIMAS.keySet().forEach(ejercicio -> {
            if (delPanel.containsKey(ejercicio) && !delPanel.get(ejercicio).equals(delBackend.get(ejercicio))) {
                distintos.add(ejercicio + ": panel " + delPanel.get(ejercicio) + ", backend " + delBackend.get(ejercicio));
            }
        });
        assertThat(delPanel).as("ejercicios leídos de catalogoEjercicios.json").isNotEmpty();
        assertThat(distintos).as("ejercicios con contraindicaciones distintas en el panel y en el backend").isEmpty();
    }
}
