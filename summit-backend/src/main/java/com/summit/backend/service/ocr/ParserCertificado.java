package com.summit.backend.service.ocr;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lee los datos de un apto físico a partir del texto del OCR, con reglas fijas (sin IA).
 *
 * <p>Si un dato no aparece de forma reconocible, queda en null: nunca se adivina. Solo se usan los renglones que
 * el OCR leyó con confianza de al menos 0,8. Es el "camino rápido" del asistente: medido con 70 aptos que nunca
 * había visto, DNI, matrícula y fecha salieron bien en el 100 % de los aptos donde encontró todos los datos
 * críticos, y el apto en el 98 %. Lee mal el nombre del médico y las patologías: por eso esos dos datos los
 * completa después un modelo de texto (AsistenteIaService).</p>
 *
 * <p>Es una traducción a Java de parser_certificado.py (versión 3) de las mediciones de la tesis.</p>
 */
public final class ParserCertificado {

    /** Lo que se pudo leer. fechaIso = "año-mes-día" tal como figura, aunque sea imposible (lo valida otro). */
    public record DatosLeidos(String pacienteNombre, String pacienteDni, String medicoNombre, String medicoMatricula,
                              Boolean apto, String fechaIso, List<String> patologias) {
    }

    private static final double MIN_CONFIANZA = 0.80;
    // UNICODE_CHARACTER_CLASS: \b, \w y las mayúsculas/minúsculas reconocen tildes y ñ (como en Python)
    private static final int U = Pattern.UNICODE_CHARACTER_CLASS;

    private static final String MAYUS = "A-ZÁÉÍÓÚÑÜ";
    private static final String MINUS = "a-záéíóúñü";
    private static final String PALABRA_NOMBRE = "[" + MAYUS + "][" + MINUS + MAYUS + "'\\-]+";
    private static final String NOMBRE = PALABRA_NOMBRE + "(?:\\s+(?:de\\s+(?:la\\s+|los\\s+)?)?" + PALABRA_NOMBRE + "){1,3}";
    // "DNI", "D.N.I. N.°", y lo que el OCR hace de eso: "DN1", "D.s.I.", "D.N.I.N.°"
    private static final String ETIQUETA_DNI =
            "(?:\\bD\\W{0,2}[NnSsHh]\\W{0,2}[Il1|]\\W{0,2}|\\b(?i:documento))(?:\\s*N\\W{0,2}[°º\"o]?\\.?)?\\s*[:#]?\\s*";

    private static final Pattern DNI = Pattern.compile(ETIQUETA_DNI + "(\\d{1,2}[.\\s]?\\d{3}[.\\s]?\\d{3})\\b", U);
    private static final Pattern DNI_SIN_ETIQUETA = Pattern.compile("(?<![\\d.])(\\d{1,2}\\.\\d{3}\\.\\d{3})(?![\\d.]\\d)", U);
    private static final Pattern MATRICULA_ANTES = Pattern.compile("M\\W{0,3}[NPH]\\W{0,3}$", U);
    private static final Pattern PACIENTE = Pattern.compile(
            "(?i:certifico\\s+que|constancia\\s+de\\s+que|consta\\s+que|paciente|apellido\\s+y\\s+nombres?|"
                    + "nombre\\s+y\\s+apellido|el\\s+se[nñ]or|la\\s+se[nñ]ora)\\s*:?\\s*"
                    + "(?:(?i:el|la)\\s+)?(?:(?i:sr|sra|srta)\\.?\\s+)?"
                    + "(" + NOMBRE + ")\\s*(?:,|" + ETIQUETA_DNI + "\\d|(?i:edad|de\\s+\\d+\\s+a))", U);
    private static final Pattern PACIENTE_ANTES_DNI = Pattern.compile("(" + NOMBRE + ")\\s*,?\\s*" + ETIQUETA_DNI + "\\d", U);
    private static final Pattern MEDICO = Pattern.compile(
            "\\b(Dra?)\\.?\\s+(" + PALABRA_NOMBRE + "(?:\\s+" + PALABRA_NOMBRE + "){1,3})", U);
    private static final Pattern MEDICO_SELLO = Pattern.compile("\\b(DRA?)\\.?\\s+([" + MAYUS + "]+(?:\\s+[" + MAYUS + "]+){1,3})\\b", U);
    private static final Pattern MATRICULA = Pattern.compile(
            "\\bM\\.?\\s*([NP])\\.?\\s*(?:N\\.?\\s*[°º]\\.?\\s*)?:?\\s*(\\d{1,3}(?:[.\\s]?\\d{3})+|\\d{3,6})\\b", U);
    private static final Pattern MATRICULA_PALABRA = Pattern.compile(
            "(?i:matr[ií]cula)\\s*(?i:(nacional|provincial))?\\s*(?:N\\.?\\s*[°º]\\.?\\s*)?:?\\s*(\\d[\\d.\\s]{2,8}\\d)", U);
    private static final Pattern TITULO = Pattern.compile(
            "\\b(?:constancia|certificado)\\s+(?:medico\\s+)?de\\s+apt\\w*(?:\\s+fisic[oa])?", U);
    private static final Pattern TITULO_OPCION = Pattern.compile("\\b(?:constancia|certificado)\\s+(?:medico\\s+)?de\\s+apt", U);
    private static final Pattern OPCION = Pattern.compile("\\bapt[oa]", U);
    private static final String NEGATIVA = "\\bno\\s+(?:se\\s+encuentra\\s+|esta\\s+|resulta\\s+)?apt";
    private static final Pattern NO_APTO = Pattern.compile(NEGATIVA, U);
    private static final Pattern NO_APTO_PALABRA = Pattern.compile(NEGATIVA + "[oa]s?\\b", U);
    private static final Pattern APTO = Pattern.compile("\\bapt[oa]s?\\b", U);
    private static final String MARCA = "^\\s*[\\(\\[]?\\s*[xX✓✔■☒]\\s*[\\)\\]]?\\s*";
    private static final Pattern SOLO_MARCA = Pattern.compile(MARCA, U);
    private static final Pattern MARCA_Y_TEXTO = Pattern.compile(MARCA + "\\w", U);

    private static final String FECHA_NUM = "\\b\\d{1,2}\\s*[/.\\-]\\s*\\d{1,2}\\s*[/.\\-]\\s*(?:\\d{4}|\\d{2})\\b";
    // El mes en letras se acepta aunque el OCR lo lea mal ("septiambre"): fechaIso lo compara con los meses reales
    private static final String FECHA_LARGA = "\\b\\d{1,2}\\s*(?:de\\s+)?[a-z]{4,10}\\s*(?:de(?:l)?\\s+)?\\d{4}\\b";
    private static final Pattern FECHA = Pattern.compile(FECHA_NUM + "|" + FECHA_LARGA, U);
    private static final Pattern NO_ES_EMISION = Pattern.compile("nacim|nac\\.|f\\.\\s*nac|vence|vencimiento|valido hasta|hasta el", U);
    private static final Pattern CIUDAD_COMA = Pattern.compile("[a-z]\\s*,\\s*$", U);

    private static final Pattern ENCABEZADO_PATOLOGIAS = Pattern.compile(
            "^(antecedentes(?: patologicos| relevantes)?|patologias?(?: previas| actuales)?|diagnosticos?|dx|hallazgos|"
                    + "enfermedades? (?:previas|actuales)|observaciones)\\b[^:]*:\\s*(.*)$", U);
    private static final Pattern FIN_DE_SECCION = Pattern.compile(
            "^(restricciones|indicaciones|indico|recomendaciones|conclusion|valido|se extiende|se encuentra|por lo expuesto|"
                    + "firma|dra?\\.|m\\.\\s*[np]\\b|"
                    + "apt[oa]\\b|no apt[oa]|examen|fecha|lugar)", U);
    private static final Pattern ANUNCIO_LISTA = Pattern.compile(
            "\\b(?:presenta|padece|diagnostic\\w*|se constata|constata|hallazgos|antecedentes|patologias?)\\b", U);
    private static final Pattern NEGACION = Pattern.compile("^(no\\b|ninguna|ninguno|sin\\b|niega|normal|nada|-+$|n/?a$)", U);
    private static final Pattern VINETA = Pattern.compile("^[-•*·—]|\\d+[.)]\\s", U);
    private static final Pattern SEPARADOR = Pattern.compile(";|\\s-\\s", U);
    private static final Pattern INICIO_ITEM = Pattern.compile("^[\\s\\-•*·—\\d.)]+", U);
    private static final Pattern FRASE_PATOLOGIA = Pattern.compile(
            "(?i)(?<!no )\\b(?:presenta|padece|con diagn[oó]stico de|antecedentes? de)\\b\\s*:?\\s*[•\\-—*·]?\\s*([^.;:•]{4,80})", U);
    private static final Pattern NO_ES_FRASE = Pattern.compile("(?i)patolog|antecedente|alteraci|diagn|siguiente", U);

    private static final Map<String, Integer> MESES = Map.ofEntries(
            Map.entry("enero", 1), Map.entry("febrero", 2), Map.entry("marzo", 3), Map.entry("abril", 4),
            Map.entry("mayo", 5), Map.entry("junio", 6), Map.entry("julio", 7), Map.entry("agosto", 8),
            Map.entry("septiembre", 9), Map.entry("setiembre", 9), Map.entry("octubre", 10),
            Map.entry("noviembre", 11), Map.entry("diciembre", 12));

    private ParserCertificado() {
    }

    public static DatosLeidos leer(List<LineaOcr> lineas) {
        List<String> textos = new ArrayList<>();
        for (LineaOcr l : lineas) {
            if (l.confianza() >= MIN_CONFIANZA && !l.texto().isBlank()) {
                textos.add(l.texto().strip());
            }
        }
        String corrido = String.join(" ", textos);   // el OCR corta las oraciones en renglones
        // El título ("Constancia de apto físico") no dice si la persona está apta
        String corridoNorm = TITULO.matcher(sinTildes(corrido).toLowerCase(Locale.ROOT)).replaceAll(" ");
        return new DatosLeidos(paciente(corrido), dni(corrido), medico(textos), matricula(corrido),
                esFormularioApto(textos) ? aptoFormulario(textos) : apto(corridoNorm), fecha(textos), patologias(textos));
    }

    // ---------- Datos ----------

    private static String dni(String corrido) {
        Matcher m = DNI.matcher(corrido);
        if (m.find()) {
            return dniValido(m.group(1));
        }
        // Sin etiqueta legible: un número con forma de DNI (12.345.678) que no sea la matrícula del médico
        m = DNI_SIN_ETIQUETA.matcher(corrido);
        while (m.find()) {
            if (!MATRICULA_ANTES.matcher(corrido.substring(Math.max(0, m.start() - 8), m.start())).find()) {
                return dniValido(m.group(1));
            }
        }
        return null;
    }

    private static String paciente(String corrido) {
        Matcher m = PACIENTE.matcher(corrido);
        if (m.find()) {
            return m.group(1).strip();
        }
        m = PACIENTE_ANTES_DNI.matcher(corrido);
        return m.find() ? m.group(1).strip() : null;
    }

    private static String medico(List<String> textos) {
        // Primero "Dr. Nombre Apellido" con mayúsculas y minúsculas; si no, "DR. NOMBRE APELLIDO" del sello
        for (String linea : textos) {
            Matcher m = MEDICO.matcher(linea);
            if (m.find() && !esMayuscula(m.group(2))) {
                return m.group(1) + ". " + m.group(2);
            }
        }
        for (String linea : textos) {
            Matcher m = MEDICO_SELLO.matcher(linea);
            if (m.find()) {
                return titulo(m.group(1)) + ". " + titulo(m.group(2));
            }
        }
        return null;
    }

    private static String matricula(String corrido) {
        Matcher m = MATRICULA.matcher(corrido);
        if (m.find()) {
            return "M." + m.group(1) + ". " + m.group(2);
        }
        m = MATRICULA_PALABRA.matcher(corrido);
        if (m.find() && m.group(1) != null) {
            return "M." + (m.group(1).toLowerCase(Locale.ROOT).startsWith("n") ? "N" : "P") + ". " + m.group(2).strip();
        }
        return null;
    }

    // Un formulario trae las dos opciones impresas en renglones distintos: "SE ENCUENTRA APTO" y "NO SE ENCUENTRA APTO".
    private static boolean esFormularioApto(List<String> textos) {
        boolean positiva = false, negativa = false;
        for (String l : textos) {
            String n = sinTildes(l).toLowerCase(Locale.ROOT);
            if (OPCION.matcher(n).find() && !TITULO_OPCION.matcher(n).find()) {
                if (NO_APTO.matcher(n).find()) {
                    negativa = true;
                } else {
                    positiva = true;
                }
            }
        }
        return positiva && negativa;
    }

    // La opción marcada es la que sigue a un renglón que es solo la marca (X, ✓) o la que empieza con la marca
    // (la pone Casillas cuando la ve en la imagen). Sin marca reconocible, no se adivina.
    private static Boolean aptoFormulario(List<String> textos) {
        for (int i = 0; i < textos.size(); i++) {
            String linea = textos.get(i);
            String norm = sinTildes(linea).toLowerCase(Locale.ROOT);
            String marcada = null;
            if (SOLO_MARCA.matcher(linea).matches() && i + 1 < textos.size()) {
                marcada = sinTildes(textos.get(i + 1)).toLowerCase(Locale.ROOT);
            } else if (MARCA_Y_TEXTO.matcher(linea).lookingAt() && norm.contains("apt")) {
                marcada = norm.replaceFirst(MARCA, "");
            }
            if (marcada != null && marcada.contains("apt")) {
                return !NO_APTO.matcher(marcada).find();
            }
        }
        return null;
    }

    private static Boolean apto(String t) {
        if (NO_APTO_PALABRA.matcher(t).find()) {
            return false;
        }
        return APTO.matcher(t).find() ? true : null;
    }

    // La fecha de emisión: no la de nacimiento ni la de vencimiento. Prioridad: el renglón dice "fecha", o es
    // "<Ciudad>, <fecha>" al pie; si no, la última que aparece.
    private static String fecha(List<String> textos) {
        int mejorPrioridad = -1, mejorRenglon = -1;
        String mejor = null;
        for (int i = 0; i < textos.size(); i++) {
            String norm = sinTildes(textos.get(i)).toLowerCase(Locale.ROOT);
            if (NO_ES_EMISION.matcher(norm).find()) {
                continue;
            }
            Matcher m = FECHA.matcher(norm);
            while (m.find()) {
                String iso = fechaIso(m.group());
                if (iso == null) {
                    continue;
                }
                int prioridad = norm.contains("fecha") ? 2 : CIUDAD_COMA.matcher(norm.substring(0, m.start())).find() ? 1 : 0;
                // Mismo criterio que max() sobre (prioridad, renglón, fecha) en Python
                if (prioridad > mejorPrioridad || (prioridad == mejorPrioridad && (i > mejorRenglon
                        || (i == mejorRenglon && iso.compareTo(mejor) > 0)))) {
                    mejorPrioridad = prioridad;
                    mejorRenglon = i;
                    mejor = iso;
                }
            }
        }
        return mejor;
    }

    private static List<String> patologias(List<String> textos) {
        List<String> encontradas = new ArrayList<>();
        int i = 0;
        while (i < textos.size()) {
            String norm = sinTildes(textos.get(i)).toLowerCase(Locale.ROOT).strip();
            Matcher m = ENCABEZADO_PATOLOGIAS.matcher(norm);
            boolean esEncabezado = m.find();
            // También anuncia una lista el renglón que termina en ":" y habla de un diagnóstico
            // ("...y presenta el siguiente diagnóstico:", "Se constata:")
            boolean anunciaLista = norm.endsWith(":") && ANUNCIO_LISTA.matcher(norm).find() && !FIN_DE_SECCION.matcher(norm).find();
            if (esEncabezado || anunciaLista) {
                List<String> items = new ArrayList<>();
                if (esEncabezado && !m.group(2).isEmpty()) {
                    items.add(textos.get(i).split(":", 2)[1]);
                }
                int j = i + 1;
                while (j < textos.size()) {
                    String siguiente = sinTildes(textos.get(j)).toLowerCase(Locale.ROOT).strip();
                    if (FIN_DE_SECCION.matcher(siguiente).find() || ENCABEZADO_PATOLOGIAS.matcher(siguiente).find()
                            || siguiente.endsWith(":")) {
                        break;
                    }
                    // Sin viñeta sigue siendo parte de la lista si es un renglón corto; un párrafo largo ya es otra cosa
                    if (!VINETA.matcher(siguiente).lookingAt() && !items.isEmpty() && siguiente.length() > 80) {
                        break;
                    }
                    items.add(textos.get(j));
                    j++;
                }
                for (String item : items) {
                    for (String parte : SEPARADOR.split(item)) {
                        String limpio = INICIO_ITEM.matcher(parte).replaceFirst("").strip();
                        while (limpio.endsWith(".")) {
                            limpio = limpio.substring(0, limpio.length() - 1);
                        }
                        limpio = limpio.strip();
                        if (!limpio.isEmpty() && !NEGACION.matcher(sinTildes(limpio).toLowerCase(Locale.ROOT)).find()
                                && limpio.length() > 3) {
                            encontradas.add(limpio);
                        }
                    }
                }
                i = j;
                continue;
            }
            i++;
        }
        // Frases dentro del texto: "presenta hipertensión arterial" (no "no presenta ...")
        Matcher f = FRASE_PATOLOGIA.matcher(String.join(" ", textos));
        while (f.find()) {
            String frase = f.group(1).strip();
            if (!NEGACION.matcher(sinTildes(frase).toLowerCase(Locale.ROOT)).find() && !NO_ES_FRASE.matcher(frase).find()) {
                encontradas.add(frase);
            }
        }
        List<String> unicas = new ArrayList<>();
        List<String> vistas = new ArrayList<>();
        for (String p : encontradas) {
            String clave = sinTildes(p).toLowerCase(Locale.ROOT);
            if (!vistas.contains(clave)) {
                vistas.add(clave);
                unicas.add(p);
            }
        }
        return unicas.size() > 10 ? unicas.subList(0, 10) : unicas;
    }

    // ---------- Utilidades ----------

    /** "Lesión" → "Lesion": quita tildes (las letras base quedan). */
    public static String sinTildes(String texto) {
        return Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    /** Solo los dígitos, si son 7 u 8 (un DNI); si no, null. */
    public static String dniValido(String texto) {
        String digitos = texto == null ? "" : texto.replaceAll("\\D", "");
        return digitos.matches("\\d{7,8}") ? digitos : null;
    }

    private static final Pattern ISO = Pattern.compile("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b", U);
    private static final Pattern DIA_MES_ANIO = Pattern.compile("\\b(\\d{1,2})\\s*[/.\\-]\\s*(\\d{1,2})\\s*[/.\\-]\\s*(\\d{4}|\\d{2})\\b", U);
    private static final Pattern MES_EN_LETRAS = Pattern.compile("\\b(\\d{1,2})\\s*(?:de\\s+)?([a-z]{4,10})\\s*(?:de(?:l)?\\s+)?(\\d{4})\\b", U);

    /**
     * "6/10/2026", "06-10-26", "6 de octubre de 2026" o "2026-10-06" → "2026-10-06" (día/mes/año, como se escribe
     * en Argentina). Un mes mal leído por el OCR ("septiambre") se acepta si se parece mucho a uno real. Una fecha
     * imposible se devuelve igual: la descarta quien la valida. Si no se reconoce, null.
     */
    public static String fechaIso(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        String t = sinTildes(texto).toLowerCase(Locale.ROOT).strip();
        Matcher m = ISO.matcher(t);
        if (m.find()) {
            return "%s-%02d-%02d".formatted(m.group(1), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        }
        m = DIA_MES_ANIO.matcher(t);
        if (m.find()) {
            String anio = m.group(3).length() == 4 ? m.group(3) : "20" + m.group(3);
            return "%s-%02d-%02d".formatted(anio, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
        }
        m = MES_EN_LETRAS.matcher(t);
        if (m.find()) {
            String mes = mesParecido(m.group(2));
            if (mes != null) {
                return "%s-%02d-%02d".formatted(m.group(3), MESES.get(mes), Integer.parseInt(m.group(1)));
            }
        }
        return null;
    }

    // El mes más parecido, si se parece al menos un 75 % (la misma medida que difflib de Python).
    private static String mesParecido(String palabra) {
        String mejor = null;
        double mejorParecido = 0.75;
        for (String mes : MESES.keySet()) {
            double parecido = 2.0 * coincidencias(palabra, mes) / (palabra.length() + mes.length());
            if (parecido > mejorParecido || (parecido == mejorParecido && mejor == null)) {
                mejorParecido = parecido;
                mejor = mes;
            }
        }
        return mejor;
    }

    // Caracteres en común según Ratcliff/Obershelp (la base de difflib): el tramo común más largo y, a cada
    // lado de él, lo mismo de nuevo.
    private static int coincidencias(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int largo = 0, enA = 0, enB = 0;
        for (int i = 0; i < a.length(); i++) {
            for (int j = 0; j < b.length(); j++) {
                int k = 0;
                while (i + k < a.length() && j + k < b.length() && a.charAt(i + k) == b.charAt(j + k)) {
                    k++;
                }
                if (k > largo) {
                    largo = k;
                    enA = i;
                    enB = j;
                }
            }
        }
        if (largo == 0) {
            return 0;
        }
        return largo + coincidencias(a.substring(0, enA), b.substring(0, enB))
                + coincidencias(a.substring(enA + largo), b.substring(enB + largo));
    }

    // "TODO EN MAYÚSCULAS" (con al menos una letra).
    private static boolean esMayuscula(String s) {
        return s.chars().anyMatch(Character::isLetter) && s.equals(s.toUpperCase(Locale.ROOT));
    }

    // "MÓNICA ITURRALDE" → "Mónica Iturralde".
    private static String titulo(String s) {
        StringBuilder r = new StringBuilder();
        boolean inicio = true;
        for (char c : s.toCharArray()) {
            r.append(inicio ? Character.toUpperCase(c) : Character.toLowerCase(c));
            inicio = !Character.isLetter(c);
        }
        return r.toString();
    }
}
