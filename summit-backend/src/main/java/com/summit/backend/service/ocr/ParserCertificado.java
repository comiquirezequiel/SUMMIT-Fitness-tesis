package com.summit.backend.service.ocr;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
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
 * críticos, y el apto en el 98 %. Las patologías y las indicaciones las completa después un modelo de texto
 * (AsistenteIaService).</p>
 *
 * <p>Con el set sintético de 50 certificados del 16/12/2026 (aptos, reposos, constancias, recetarios) se agregó: el
 * reposo es NO apto, "no presenta patologías que contraindiquen..." es apto, el paciente escrito "APELLIDO, Nombre"
 * o "Nombre (DNI ...)" y la patología y las indicaciones en medio de una oración. Encontró todos los datos críticos en 36 de los 50 (antes 10), sin
 * ningún error en ellos.</p>
 *
 * <p>Con el lote de 100 certificados del 17/12/2026 se cambió el criterio del reposo: cuenta como apto (es por unos
 * días; {@link #reposo} dice hasta cuándo) y solo un "NO APTO" escrito es no apto. El nombre del médico ya no se lee:
 * no se guarda ni se usa para decidir nada (fue el dato que peor se leía, porque la firma suele tapar el sello); de
 * quien firma queda la matrícula, que sí se controla.</p>
 *
 * <p>Es una traducción a Java de parser_certificado.py (versión 3) de las mediciones de la tesis.</p>
 */
public final class ParserCertificado {

    /** Lo que se pudo leer. fechaIso = "año-mes-día" tal como figura, aunque sea imposible (lo valida otro). */
    public record DatosLeidos(String pacienteNombre, String pacienteDni, String medicoMatricula,
                              Boolean apto, String fechaIso, List<String> patologias) {
    }

    /**
     * Un reposo indicado en el certificado. dias, desde y vuelve (el día en que puede volver a entrenar) son null si
     * no se pudieron leer: "Indico reposo laboral de 5 (cinco) días a partir del 05/03/2026" → 5, 05/03, 10/03.
     */
    public record Reposo(Integer dias, LocalDate desde, LocalDate vuelve) {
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
    // El nombre justo antes del DNI, también entre paréntesis: "Tomás Iván Zabala (DNI N.° 56.496.749)"
    private static final Pattern PACIENTE_ANTES_DNI = Pattern.compile("(" + NOMBRE + ")\\s*,?\\s*\\(?\\s*" + ETIQUETA_DNI + "\\d", U);
    // Apellido en mayúsculas, coma y nombre, antes del DNI: "Sra. RAMÍREZ, Mariana Inés (DNI N.° 33584085)",
    // "Paciente: FERRARO, Mariana DNI: 52856147"
    private static final Pattern APELLIDO_COMA_NOMBRE = Pattern.compile(
            "\\b([" + MAYUS + "]{2,}(?:\\s+[" + MAYUS + "]{2,})?)\\s*,\\s*(" + PALABRA_NOMBRE + "(?:\\s+" + PALABRA_NOMBRE + "){0,2})"
                    + "\\s*,?\\s*\\(?\\s*" + ETIQUETA_DNI + "\\d", U);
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
    // Un certificado de reposo ("se indica reposo laboral por 4 días", "Indico reposo escolar de 3 días"): mientras
    // dure, la persona no puede entrenar; después sí. No cuenta "FC en reposo" ni "ECG en reposo".
    private static final Pattern REPOSO = Pattern.compile(
            "\\b(?:indic\\w*|guard\\w*|requiere|necesita|prescrib\\w*)\\s+(?:de\\s+|un\\s+|el\\s+)?reposo\\b"
                    + "|\\breposo\\s+(?:laboral|escolar|deportivo|absoluto|relativo|domiciliario|fisico|medico|de\\s*\\d|por\\s*\\d)", U);
    // Por cuántos días: "reposo laboral de 5 (cinco) días", "reposo por 48 horas", "reposo deportivo por dos semanas"
    private static final String CANTIDAD = "\\d{1,3}|una?|uno|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce|trece"
            + "|catorce|quince|veinte|treinta";
    private static final Pattern REPOSO_DIAS = Pattern.compile(
            "\\breposo\\b[^.]{0,40}?\\b(?:de|por|durante)\\s+(" + CANTIDAD + ")\\s*(?:\\(\\s*[a-z]+\\s*\\)\\s*)?"
                    + "(dias?|horas?|hs\\b|semanas?)", U);
    private static final Pattern REPOSO_HASTA = Pattern.compile("\\breposo\\b[^.]{0,80}?\\bhasta\\s+el\\s+(?:dia\\s+)?", U);
    private static final Pattern DESDE = Pattern.compile("^[^.]{0,30}?\\b(?:a\\s+partir\\s+del?|desde\\s+el)\\s+(?:dia\\s+)?", U);
    private static final Map<String, Integer> NUMEROS = Map.ofEntries(
            Map.entry("un", 1), Map.entry("una", 1), Map.entry("uno", 1), Map.entry("dos", 2), Map.entry("tres", 3),
            Map.entry("cuatro", 4), Map.entry("cinco", 5), Map.entry("seis", 6), Map.entry("siete", 7), Map.entry("ocho", 8),
            Map.entry("nueve", 9), Map.entry("diez", 10), Map.entry("once", 11), Map.entry("doce", 12), Map.entry("trece", 13),
            Map.entry("catorce", 14), Map.entry("quince", 15), Map.entry("veinte", 20), Map.entry("treinta", 30));
    // Aptos que no usan la palabra "apto": "no presentando signos ni síntomas de patologías que contraindiquen su
    // participación en...", "No se constatan patologías que contraindiquen...", "sin contraindicaciones"
    private static final Pattern SIN_CONTRAINDICACION = Pattern.compile(
            "\\bno\\s*(?:presenta\\w*|se\\s+constata\\w*|se\\s+observa\\w*|se\\s+detecta\\w*|se\\s+encuentra\\w*|registra|"
                    + "tiene|evidencia)\\b[^.]{0,140}?\\b(?:contraindi\\w*|impid\\w*)"
                    + "|\\bsin\\s+contraindicaciones?\\b|\\bno\\s+(?:existen|hay|presenta)\\s+contraindicaciones?\\b"
                    + "|\\ben\\s+condiciones\\s+(?:fisicas\\s+)?(?:de|para)\\s+(?:realizar|practicar|participar)", U);
    // Una constancia de que la persona está en tratamiento: no dice si puede hacer actividad física
    private static final Pattern CONSTANCIA = Pattern.compile(
            "\\bconstancia\\b.{0,250}?\\b(?:tratamiento|seguimiento|control|paciente\\s+de\\s+este)", U);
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
    // También lo que el OCR pega: "Norefiere", "Noposee"
    private static final Pattern NEGACION = Pattern.compile(
            "^(no\\b|no(?:refiere|posee|presenta|tiene|registra)|ninguna|ninguno|sin\\b|niega|normal|nada|-+$|n/?a$)", U);
    private static final Pattern VINETA = Pattern.compile("^[-•*·—]|\\d+[.)]\\s", U);
    private static final Pattern SEPARADOR = Pattern.compile(";|\\s-\\s", U);
    private static final Pattern INICIO_ITEM = Pattern.compile("^[\\s\\-•*·—\\d.)]+", U);
    // "presenta hipertensión", "presentando un cuadro compatible con lumbalgia aguda", "padece gonartrosis",
    // "se encuentra bajo mi control por asma", "en seguimiento por hipotiroidismo". Los puntos entre dígitos
    // (códigos CIE-10 como J02.9) no cortan la frase.
    private static final Pattern FRASE_PATOLOGIA = Pattern.compile(
            "(?i)(?<!no )(?<!no\\. )(?<!\\p{L})(?:presenta(?:ndo)?|padece|bajo\\s+mi\\s+control\\s+por|en\\s+seguimiento\\s+por|"
                    + "en\\s+tratamiento\\s+por|con\\s+diagn[oó]stico\\s+de|antecedentes?\\s+de)\\b\\s*:?\\s*[•\\-—*·]?\\s*"
                    + "(?:un\\s+)?(?:cuadro\\s+(?:compatible\\s+con|de)\\s+)?(?:diagn[oó]stico\\s+)?"
                    + "((?:[^.;:•]|(?<=\\d)\\.(?=\\d)){4,120})", U);
    // "signos" o "síntomas" solo al principio ("presenta signos vitales normales"): "dengue sin signos de alarma" es
    // una patología
    private static final Pattern NO_ES_FRASE = Pattern.compile(
            "(?i)patolog|antecedente|alteraci|diagn|siguiente|buena|adecuad|^\\W*(?:signos|s[ií]ntomas)\\b|impid|contraindi", U);
    // Un código CIE-10 en el texto, con lo que el OCR hace de la etiqueta ("C1E-10", "Dx")
    private static final Pattern CODIGO_CIE = Pattern.compile(
            "\\(?\\s*(?:(?i:CIE|C1E|CLE)\\s*-?\\s*10|\\bDx\\b)\\s*:?\\s*([A-TV-Z]\\d{2}(?:\\.[0-9OIl])?)?\\s*\\)?"
                    + "|\\b[A-TV-Z]\\d{2}\\.[0-9OIl]\\b", U);
    // Hasta dónde llega el nombre de la patología: "lumbalgia crónica mecánica, en tratamiento con..."
    private static final Pattern FIN_DE_PATOLOGIA = Pattern.compile(
            "(?i),|;|\\s[–—-]\\s|\\s(?:actualmente|en\\s+tratamiento|desde|con\\s+buena|indico|se\\s+indica|por\\s+tal)\\b", U);
    // Las indicaciones del médico: "recomendaciones: a, b y c", "debiendo evitar...", "Evitar ...", "evitando ..."
    private static final Pattern RECOMENDACIONES = Pattern.compile("(?i)recomendaciones\\s*:\\s*([^.]{5,400})", U);
    private static final Pattern EVITAR = Pattern.compile(
            "(?i)\\b(?:debiendo\\s+)?(evitar|evitando|no\\s+realizar|no\\s+levantar)\\s+([^.]{3,200})", U);
    private static final Pattern FIN_DE_INDICACION = Pattern.compile(
            "(?i),?\\s*(?:con\\s+control|control\\s+en|cumpliendo|para\\s+ser\\s+presentad|se\\s+extiende)\\b.*$", U);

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
        return new DatosLeidos(paciente(corrido), dni(corrido), matricula(corrido),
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
        m = APELLIDO_COMA_NOMBRE.matcher(corrido);
        if (m.find()) {
            return m.group(2).strip() + " " + titulo(m.group(1).strip());   // "Mariana Inés Ramírez"
        }
        m = PACIENTE_ANTES_DNI.matcher(corrido);
        return m.find() ? m.group(1).strip() : null;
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
        // Un reposo es por unos días: después puede entrenar. Criterio del gimnasio (17/12/2026): cuenta como apto y
        // se avisa hasta cuándo es el reposo (reposo(...)). Solo un "NO APTO" escrito es no apto.
        if (REPOSO.matcher(t).find() || APTO.matcher(t).find()) {
            return true;
        }
        return SIN_CONTRAINDICACION.matcher(t).find() ? true : null;
    }

    /**
     * true si el texto es una constancia de tratamiento o seguimiento que no dice nada sobre la actividad física
     * (ni apto, ni no apto, ni reposo, ni contraindicaciones). Ahí "apto" queda en null porque el certificado no lo
     * dice, no porque no se pudo leer: ningún modelo lo va a leer mejor.
     */
    public static boolean noHablaDeAptitud(List<LineaOcr> lineas) {
        String t = textoLegible(lineas);
        return CONSTANCIA.matcher(t).find() && !APTO.matcher(t).find() && !REPOSO.matcher(t).find()
                && !SIN_CONTRAINDICACION.matcher(t).find() && !t.contains("contraindic") && !t.contains("actividad fisica");
    }

    // Los renglones leídos con confianza, en una sola línea, sin tildes y en minúsculas
    private static String textoLegible(List<LineaOcr> lineas) {
        return sinTildes(String.join(" ", lineas.stream().filter(l -> l.confianza() >= MIN_CONFIANZA)
                .map(LineaOcr::texto).toList())).toLowerCase(Locale.ROOT);
    }

    /** true si el texto indica reposo (laboral, escolar, deportivo...): mientras dure, la persona no puede entrenar. */
    public static boolean indicaReposo(List<LineaOcr> lineas) {
        String t = textoLegible(lineas);
        return REPOSO.matcher(t).find();
    }

    /** El reposo de los renglones del certificado; null si no indica reposo. */
    public static Reposo reposo(List<LineaOcr> lineas, String fechaEmisionIso) {
        return lineas == null ? null : reposo(String.join(" ", lineas.stream().filter(l -> l.confianza() >= 0.5)
                .map(LineaOcr::texto).toList()), fechaEmisionIso);
    }

    /**
     * El reposo que indica un texto: cuántos días, desde cuándo (la fecha escrita o, si dice "a partir de la fecha",
     * la de emisión) y el día en que puede volver a entrenar. "5 días a partir del 05/03" son el 5, 6, 7, 8 y 9:
     * vuelve el 10/03. null si el texto no indica reposo.
     */
    public static Reposo reposo(String texto, String fechaEmisionIso) {
        if (texto == null) {
            return null;
        }
        String t = sinTildes(texto).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (!REPOSO.matcher(t).find()) {
            return null;
        }
        LocalDate emision = fechaValida(fechaEmisionIso);
        Matcher hasta = REPOSO_HASTA.matcher(t);
        if (hasta.find()) {
            LocalDate fin = fechaAlPrincipio(t.substring(hasta.end()));
            if (fin != null) {
                Integer dias = emision == null || fin.isBefore(emision) ? null : (int) ChronoUnit.DAYS.between(emision, fin) + 1;
                return new Reposo(dias, emision, fin.plusDays(1));
            }
        }
        Matcher m = REPOSO_DIAS.matcher(t);
        if (!m.find()) {
            return new Reposo(null, null, null);
        }
        int cantidad = m.group(1).matches("\\d+") ? Integer.parseInt(m.group(1)) : NUMEROS.get(m.group(1));
        String unidad = m.group(2);
        int dias = unidad.startsWith("sem") ? cantidad * 7 : unidad.startsWith("h") ? (cantidad + 23) / 24 : cantidad;
        if (dias <= 0 || dias > 365) {
            return new Reposo(null, null, null);
        }
        LocalDate desde = emision;
        Matcher d = DESDE.matcher(t.substring(m.end()));
        if (d.find()) {
            LocalDate escrita = fechaAlPrincipio(t.substring(m.end() + d.end()));
            if (escrita != null) {
                desde = escrita;
            }
        }
        return new Reposo(dias, desde, desde == null ? null : desde.plusDays(dias));
    }

    // La fecha con la que empieza el texto ("05/03/2026, debiendo..."), o null
    private static LocalDate fechaAlPrincipio(String texto) {
        Matcher f = Pattern.compile("^\\s*(" + FECHA_NUM + "|" + FECHA_LARGA + ")", U).matcher(texto);
        return f.find() ? fechaValida(fechaIso(f.group(1))) : null;
    }

    private static LocalDate fechaValida(String iso) {
        try {
            return iso == null ? null : LocalDate.parse(iso);
        } catch (DateTimeParseException e) {
            return null;
        }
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
        String corrido = String.join(" ", textos);
        Matcher f = FRASE_PATOLOGIA.matcher(corrido);
        while (f.find()) {
            String frase = nombreDePatologia(f.group(1));
            if (frase != null && !NEGACION.matcher(sinTildes(frase).toLowerCase(Locale.ROOT)).find()
                    && !NO_ES_FRASE.matcher(frase).find()) {
                encontradas.add(frase);
            }
        }
        // Solo el código ("presenta Dx J02.9", "patología codificada CIE-10 E78.2"): mejor el código que nada
        if (encontradas.isEmpty()) {
            Matcher c = CODIGO_CIE.matcher(corrido);
            while (c.find()) {
                String codigo = c.group(1) != null ? c.group(1) : c.group().strip();
                if (codigo.matches("[A-TV-Z]\\d{2}(\\.[0-9OIl])?")) {
                    encontradas.add("CIE-10 " + codigo.charAt(0) + codigo.substring(1).replace('O', '0').replace('I', '1').replace('l', '1'));
                }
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

    // "S93.4 – esguince de tobillo derecho grado I-II. Indico..." → "esguince de tobillo derecho grado I-II": sin los
    // códigos CIE-10, hasta la primera coma o guion, y de no más de 8 palabras. null si no queda nada.
    private static String nombreDePatologia(String frase) {
        String sinCodigos = CODIGO_CIE.matcher(frase).replaceAll(" ").replaceAll("\\s+", " ").strip()
                .replaceAll("^[\\s–—\\-:]+", "");
        Matcher fin = FIN_DE_PATOLOGIA.matcher(sinCodigos);
        String nombre = (fin.find() ? sinCodigos.substring(0, fin.start()) : sinCodigos).strip();
        String[] palabras = nombre.split("\\s+");
        if (palabras.length > 8) {
            nombre = String.join(" ", Arrays.copyOf(palabras, 8));
        }
        nombre = nombre.replaceAll("[\\s–—\\-(]+$", "").strip();
        return nombre.length() > 3 ? nombre : null;
    }

    /**
     * Lo que el médico indica evitar o cuidar, con reglas: los renglones de "recomendaciones: a, b y c" y las frases
     * "debiendo evitar...", "Evitar ...", "evitando ...". Completa lo que el modelo de texto chico no encuentra
     * (en el set de 50 del 16/12 devolvía la lista vacía en la mayoría).
     */
    public static List<String> indicaciones(List<LineaOcr> lineas) {
        String t = String.join(" ", lineas.stream().filter(l -> l.confianza() >= MIN_CONFIANZA).map(l -> l.texto().strip()).toList());
        List<String> encontradas = new ArrayList<>();
        Matcher m = RECOMENDACIONES.matcher(t);
        while (m.find()) {
            for (String parte : m.group(1).split(",\\s*")) {
                agregarIndicacion(encontradas, parte);
            }
        }
        m = EVITAR.matcher(t);
        while (m.find()) {
            String verbo = m.group(1).toLowerCase(Locale.ROOT).startsWith("evit") ? "Evitar" : titulo(m.group(1).toLowerCase(Locale.ROOT));
            agregarIndicacion(encontradas, verbo + " " + m.group(2));
        }
        return encontradas.size() > 10 ? encontradas.subList(0, 10) : encontradas;
    }

    // Agrega una indicación limpia, si no repite (ni contiene, ni está contenida en) una que ya está
    private static void agregarIndicacion(List<String> encontradas, String texto) {
        String limpia = FIN_DE_INDICACION.matcher(texto.strip()).replaceFirst("").strip();
        while (limpia.endsWith(".") || limpia.endsWith(",")) {
            limpia = limpia.substring(0, limpia.length() - 1).strip();
        }
        if (limpia.length() < 6) {
            return;
        }
        limpia = Character.toUpperCase(limpia.charAt(0)) + limpia.substring(1);
        String clave = sinTildes(limpia).toLowerCase(Locale.ROOT);
        for (String ya : encontradas) {
            String otra = sinTildes(ya).toLowerCase(Locale.ROOT);
            if (otra.contains(clave) || clave.contains(otra)) {
                return;
            }
        }
        encontradas.add(limpia.length() > 150 ? limpia.substring(0, 150).strip() : limpia);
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
