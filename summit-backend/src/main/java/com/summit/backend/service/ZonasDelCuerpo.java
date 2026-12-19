package com.summit.backend.service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Diccionario del certificado médico → etiquetas de contraindicación del catálogo.
 *
 * <p><b>Para qué:</b> la regla firme marca un ejercicio si lo que dice el certificado del socio coincide con sus
 * contraindicaciones. Comparando solo el texto, "Condromalacia rotuliana" no coincidía con RODILLA ni "Lumbalgia" con
 * LUMBAR, y una hipertensión no marcaba nada. Con este diccionario la regla entiende los sinónimos y los términos
 * médicos más comunes de los aptos, sin IA: es instantáneo, siempre da lo mismo y se puede explicar
 * ("se marca porque la patología dice rotuliana, que es la rodilla").</p>
 *
 * <p>Hay dos clases de etiquetas:</p>
 * <ul>
 *   <li><b>Zonas y condiciones</b> (RODILLA, LUMBAR, CARDIACO, EMBARAZO...): salen de las patologías.</li>
 *   <li><b>Movimientos</b> (CARGA_AXIAL, SOBRE_CABEZA, AGARRE...): salen de las indicaciones del médico, como
 *       "Evitar peso muerto y cargas axiales". La auditoría clínica mostró que las patologías solas no alcanzan: una
 *       cervicalgia no dice nada de la sentadilla con barra, pero "evitar cargas sobre los hombros" sí.</li>
 * </ul>
 *
 * <p>El texto se lee por partes (separadas por comas, puntos, punto y coma o " - "). Cada parte:</p>
 * <ul>
 *   <li>si es una negación ("Sin antecedentes cardíacos", "Hipertensión descartada", "Rodilla sin alteraciones"),
 *       no marca nada;</li>
 *   <li>si es una indicación ("Evitar...", "No realizar...", "Sin impacto"), marca solo movimientos: "evitar cargas
 *       sobre los hombros" habla de dónde va la carga, no de un hombro lesionado;</li>
 *   <li>si no, marca zonas, condiciones y también movimientos ("Hernia de disco - cargas axiales contraindicadas").</li>
 * </ul>
 *
 * <p>Las enfermedades agudas de los certificados de reposo (dengue, gripe, COVID, gastroenteritis, varicela,
 * conjuntivitis, otitis...) no bloquean ejercicios: pasan en unos días. Tienen un aviso con lo que no conviene hacer
 * mientras se recupera y cuándo volver, armado el 17/12/2026 con guías de manejo clínico y de vuelta al deporte (CDC,
 * OPS, British Journal of Sports Medicine, Aspetar); lo ven el profesor en el resumen del certificado y el constructor
 * de rutinas. Son orientativos: lo que indica el médico del certificado manda.</p>
 *
 * <p>Se prueba con las patologías e indicaciones de patologias_simuladas.tsv (ZonasDelCuerpoTest). Si el gimnasio
 * carga una etiqueta nueva que el diccionario no conoce (por ejemplo MANO), igual funciona por coincidencia de texto
 * ("Fractura de mano" contiene MANO).</p>
 */
public final class ZonasDelCuerpo {

    // Se buscan en el texto sin tildes y en mayúsculas. \b: palabra completa (para siglas como LCA o L5).
    private static final Map<String, Pattern> ZONAS = new LinkedHashMap<>();
    private static final Map<String, Pattern> MOVIMIENTOS = new LinkedHashMap<>();
    // Condiciones que no marcan ejercicios del catálogo pero tienen un aviso (dengue, gripe, celiaquía...)
    private static final Map<String, Pattern> CONDICIONES = new LinkedHashMap<>();
    // Lo que conviene saber de una condición aunque no haya ejercicios para evitar (o además de evitarlos)
    private static final Map<String, String> AVISOS = new LinkedHashMap<>();

    // La hernia de disco es de la columna (LUMBAR, CERVICAL o DORSAL según el nivel), no de la pared abdominal
    private static final String DISCO = "(HERNIAS? (DE DISCO|DISCAL(ES)?)|PROTRUSION(ES)? DISCAL(ES)?|DISCOPATIA)";
    private static final String NO_ES_LUMBAR = "(?!.*(CERVIC|DORSAL|\\bC[1-7]\\b|\\bD([1-9]|1[0-2])\\b))";

    static {
        // Raíces al principio de palabra (\b): "persistente" no es STENT, "hombre" no es HOMBRO, "rótulo" no es rótula
        zona("RODILLA", "RODILL|\\bROTULA\\b|\\bROTULIAN|PRERROTULIAN|MENISC|LIGAMENTO CRUZADO|\\bLCA\\b|\\bLCP\\b"
                + "|PATEL|CONDROMALACIA|GONARTROSIS|GONALG|OSGOOD|CINTILLA ILIOTIBIAL|BANDA ILIOTIBIAL|PATA DE GANSO");
        zona("LUMBAR", "LUMB|CIATI|CIATALG|\\bL[1-5]\\b|\\bS1\\b|ESPONDILOLISTESIS|ESPONDILOLISIS|SACROIL"
                + "|ESCOLIOSIS|ESPALDA BAJA|ZONA BAJA DE LA ESPALDA|" + DISCO + NO_ES_LUMBAR);
        zona("DORSAL", "DORSALGIA|CIFOSIS|ESCOLIOSIS|SCHEUERMANN|\\bDORSAL\\b|(?<!VITAMINA )\\bD([1-9]|1[0-2])\\b|ESPALDA ALTA");
        // Solo la de la pared abdominal (inguinal, umbilical, eventración): la presión abdominal la empeora
        zona("HERNIA", "\\bHERNIAS?\\b(?! (DE DISCO|DISCAL|HIATAL|DE HIATO|LUMBAR|CERVICAL|DORSAL|[LCD]\\d))"
                + "|EVENTRACI|DIASTASIS|HERNIOPLAST|HERNIORRAF");
        zona("HOMBRO", "\\bHOMBROS?\\b|MANGUITO|SUPRAESPIN|SUBACROMIAL|CLAVICUL|ACROMIO|GLENOHUMERAL"
                + "|BURSITIS SUBDELTOIDEA|CAPSULITIS ADHESIVA|LABRUM|\\bSLAP\\b|BANKART|BICIPITAL"
                + "|PORCION LARGA DEL BICEPS|(TENDINITIS|TENDINOPATIA) DEL BICEPS(?! DISTAL)");
        // "Cuello femoral" es la cadera, no el cuello
        zona("CERVICAL", "CERVIC|CUELLO(?! (FEMORAL|DEL FEMUR|DE FEMUR|DEL PIE|UTERINO|DEL UTERO))|TORTICOLIS"
                + "|\\bC[1-7]\\b|LATIGAZO|TRAPECIO");
        zona("CADERA", "CADERA|COXAL|COXARTROSIS|COXO|ACETABUL|TROCANTER|PUBALGIA|CUELLO (FEMORAL|DEL FEMUR|DE FEMUR)");
        // La prótesis tiene sus propias precauciones (no cruzar la pierna, no flexionar más de 90°): la aducción, que
        // con una artrosis es solo "precaución", con una prótesis se evita
        zona("CADERA_PROTESIS", "(PROTESIS|ARTROPLASTIA|REEMPLAZO)( TOTAL| PARCIAL)? DE CADERA|\\bPTC\\b");
        zona("TOBILLO", "TOBILLO|FASCITIS|FASCEITIS|AQUIL|TALALGIA|\\bTALON|CALCANE|ESPOLON|PERONE|METATARS");
        zona("CODO", "\\bCODOS?\\b|EPICONDIL|EPITROCLE|OLECRAN|BICEPS DISTAL");
        zona("MUNECA", "MUNECA|CARPIAN|\\bCARPO\\b|ESCAFOIDES|RADIO DISTAL|FRACTURA DE RADIO|QUERVAIN|COLLES");
        zona("ASMA", "ASMA|BRONCOESPASMO|\\bEPOC\\b|PULMONAR OBSTRUCTIVA|BRONQUITIS CRONICA|HIPERREACTIVIDAD BRONQUIAL");
        // Condiciones que no son de una zona: el esfuerzo con cargas pesadas o sostenido sube la presión. Incluye los
        // síntomas cardíacos en estudio (dolor precordial, síncope, palpitaciones): son los de mayor riesgo
        zona("CARDIACO", "\\bHIPERTENSI(?!ON (OCULAR|INTRAOCULAR|ENDOCRANEANA|INTRACRANEAL))|\\bHTA\\b|CARDI"
                + "|CORONARI|INFARTO|\\bSTENTS?\\b|ANGIOPLAST|ARRITMI|FIBRILACI|EXTRASISTOL|MARCAPASO|ANEURISMA|WOLFF"
                + "|VALVULOPAT|ESTENOSIS (AORTICA|MITRAL|VALVULAR)|BLOQUEO (DE RAMA|AV\\b|AURICULOVENTRICULAR)"
                + "|\\bACV\\b|ACCIDENTE CEREBROVASCULAR|PRECORDIAL|\\bANGINA(?!S)|\\bANGOR\\b|DOLOR TORACICO|DOLOR DE PECHO"
                + "|OPRESION (TORACICA|EN EL PECHO)|SINCOPE|PALPITACION|DISNEA DE ESFUERZO");
        zona("EMBARAZO", "EMBARAZ|GESTACI|GESTANTE|PUERPERI|POST ?PARTO|POSPARTO|CESAREA");
        // Los huesos frágiles no toleran la flexión ni el giro de la columna con carga
        zona("OSTEOPOROSIS", "OSTEOPOROSIS|OSTEOPENIA|BAJA DENSIDAD OSEA");
        // La presión dentro del ojo sube al aguantar la respiración con cargas pesadas y con la cabeza abajo
        zona("OJOS", "GLAUCOMA|RETIN|HIPERTENSION (OCULAR|INTRAOCULAR)|PRESION INTRAOCULAR|VITRECTOMIA");
        // Una crisis con una barra sobre la cara o colgado de una barra
        zona("EPILEPSIA", "EPILEP|CONVULSI|COMICIAL");
        // No contraindica ejercicios, pero tiene cuidados (aviso)
        zona("DIABETES", "DIABET|\\bDBT\\b|\\bDM ?(1|2|I|II)\\b|INSULINODEPENDIENTE");

        // Condiciones que no tocan el catálogo (no marcan ejercicios), solo traen un aviso. Crónicas que no limitan el
        // ejercicio, con cuidados:
        condicion("CELIAQUIA", "CELIAC|CELIAQU|\\bK90\\b");
        condicion("HIPOTIROIDISMO", "HIPOTIROID|TIROIDITIS|HASHIMOTO|\\bE0[36]\\b");
        condicion("DISLIPEMIA", "DISLIPEMIA|DISLIPIDEMIA|COLESTEROL|TRIGLICERID|\\bE78\\b");
        // Agudas (certificados de reposo): pasan en unos días, el aviso dice qué evitar mientras tanto y cuándo volver.
        // Los códigos CIE-10 cuentan porque a veces el certificado trae solo el código ("Dx A90").
        condicion("DENGUE", "DENGUE|\\bA9[01]\\b");
        condicion("INFECCION_RESPIRATORIA", "GRIPE|GRIPAL|INFLUENZA|COVID|SARS.?COV|CORONAVIRUS|BRONQUITIS(?! CRONICA)"
                + "|BRONQUIOLITIS|NEUMONI|\\bJ1[0-8]\\b|\\bJ20\\b|\\bU07\\b");
        // "Anginas" es como se le dice a la amigdalitis (la angina de pecho es CARDIACO)
        condicion("GARGANTA", "FARINGITIS|AMIGDALITIS|LARINGITIS|\\bANGINAS\\b|ESTREPTOC|\\bJ0[23]\\b");
        condicion("OIDO", "OTITIS|SINUSITIS|\\bH6[56]\\b|\\bJ01\\b");
        condicion("GASTROENTERITIS", "GASTROENTERITIS|ENTEROCOLITIS|DIARREA|INTOXICACION ALIMENTARIA|\\bA0[89]\\b");
        condicion("VARICELA", "VARICELA|\\bB01\\b");
        condicion("CONJUNTIVITIS", "CONJUNTIVITIS|\\bH10\\b");
        condicion("MIGRANA", "MIGRANA|JAQUECA|CEFALEA|\\bG4[34]\\b");
        condicion("INFECCION_URINARIA", "INFECCION (URINARIA|DEL TRACTO URINARIO|DE (LAS )?VIAS URINARIAS)|\\bITU\\b|CISTITIS"
                + "|PIELONEFRITIS|\\bN39\\b|\\bN30\\b");
        condicion("MONONUCLEOSIS", "MONONUCLEOSIS|EPSTEIN.?BARR|\\bB27\\b");

        // Movimientos que el médico pide evitar
        movimiento("CARGA_AXIAL", "AXIAL|COMPRESION (AXIAL|DE (LA )?COLUMNA|VERTEBRAL)|CARGAS? SOBRE LA COLUMNA|PESO MUERTO");
        movimiento("SOBRE_CABEZA", "(POR )?(ENCIMA|SOBRE) DE LA CABEZA|SOBRE LA CABEZA|OVERHEAD|TRAS NUCA|DETRAS DE LA NUCA"
                + "|POR ENCIMA DEL? (NIVEL DEL? )?(HOMBRO|HOMBROS)|BRAZOS? (EN ALTO|ARRIBA)|PRESS MILITAR");
        movimiento("CARGA_HOMBROS", "(CARGAS?|PESOS?|BARRA) SOBRE (LOS |EL )?HOMBROS?|TRAS NUCA|DETRAS DE LA NUCA|SOBRE (LA )?NUCA"
                + "|SOBRE EL TRAPECIO");
        movimiento("AGARRE", "AGARRE|PRENSION|TRACCION|COLGARSE|EJERCICIOS? EN SUSPENSION");
        movimiento("APOYO_MUNECA", "APOYO.{0,30}MUNECA|MUNECAS?.{0,20}APOYO|(PESO|CARGA) SOBRE (LAS |LA )?MUNECA"
                + "|EXTENSION FORZADA DE (LA )?MUNECA|FLEXIONES DE BRAZOS|LAGARTIJAS");
        movimiento("FLEXION_TRONCO", "FLEXION(ES)? (ANTERIOR )?(DE|DEL) (TRONCO|COLUMNA)|INCLINAR EL TRONCO|ABDOMINALES|CRUNCH");
        movimiento("VALSALVA", "VALSALVA|APNEA|AGUANTAR LA RESPIRACION|ESFUERZOS? (MAXIMOS?|DE MAXIMA INTENSIDAD|INTENSOS)"
                + "|MAXIMA INTENSIDAD|CARGAS? (MAXIMAS|PESADAS|ELEVADAS)|ISOMETRIC");
        movimiento("SENTADILLA_PROFUNDA", "SENTADILLA|CUCLILLAS|FLEXION PROFUNDA DE (LA )?RODILLA|HIPERFLEXION DE (LA )?RODILLA"
                + "|ARRODILLAR");
        movimiento("EXTENSION_RODILLA", "EXTENSION DE (LA )?RODILLA|EXTENSION(ES)? DE CUADRICEPS|(SILLON|CAMILLA) DE CUADRICEPS");
        // "Síndrome de impacto subacromial" es el hombro, no saltar: el impacto tiene que estar calificado
        movimiento("IMPACTO", "(ALTO|BAJO|SIN|CON) IMPACTO|(EJERCICIOS?|ACTIVIDAD(ES)?|DEPORTES?) DE (ALTO )?IMPACTO"
                + "|EVITAR (EL )?IMPACTO|\\bSALT(OS?|AR)\\b|\\bCARRERAS?\\b|\\bCORRER\\b|\\bTROTE\\b|PLIOMETR");

        AVISOS.put("ASMA", "Asma: no contraindica ejercicios de musculación. Entrada en calor progresiva, broncodilatador "
                + "a mano y parar si aparece falta de aire.");
        AVISOS.put("CARDIACO", "Cardíaco: evitar aguantar la respiración (maniobra de Valsalva) y las cargas máximas; "
                + "preferir series de más repeticiones con menos peso. Ante dolor de pecho, mareo o falta de aire, parar.");
        AVISOS.put("EPILEPSIA", "Epilepsia: preferir máquinas a los pesos libres y entrenar acompañado.");
        AVISOS.put("OJOS", "Ojos: evitar aguantar la respiración con cargas pesadas y las posiciones con la cabeza abajo.");
        AVISOS.put("EMBARAZO", "Embarazo: desde el segundo trimestre evitar estar mucho tiempo boca arriba y los "
                + "ejercicios con riesgo de caída; seguir lo que indique el obstetra.");
        AVISOS.put("DIABETES", "Diabetes: no contraindica ejercicios. Controlar la glucemia antes y después, no entrenar "
                + "en ayunas y tener a mano algo dulce por si baja el azúcar.");
        AVISOS.put("TOBILLO", "Tobillo o pie: sin saltos, carrera ni cambios bruscos de dirección hasta que el médico o el "
                + "kinesiólogo lo autorice; trabajar el equilibrio de a poco. En un esguince, volver antes de tiempo es la "
                + "causa más común de que se repita.");
        AVISOS.put("CELIAQUIA", "Celiaquía: no limita el ejercicio. Puede haber anemia o huesos más débiles: si se cansa más "
                + "de lo normal, bajar la intensidad; los ejercicios con peso ayudan a los huesos. Snacks y suplementos, solo "
                + "los que digan sin TACC.");
        AVISOS.put("HIPOTIROIDISMO", "Hipotiroidismo: con el tratamiento al día no limita el ejercicio; al principio puede "
                + "cansarse más: subir las cargas de a poco.");
        AVISOS.put("DISLIPEMIA", "Colesterol o triglicéridos altos: no limitan el ejercicio y el aeróbico regular ayuda. Si "
                + "además hay hipertensión o un problema cardíaco, seguir ese aviso.");
        AVISOS.put("DENGUE", "Dengue: no entrenar hasta el alta médica. Después, volver de a poco (intensidad y cargas bajas; "
                + "el cansancio puede durar semanas). Mientras las plaquetas estén bajas, nada de deportes de contacto, cargas "
                + "máximas ni ejercicios con riesgo de golpes o caídas, por el riesgo de sangrado. Hidratarse bien; ante "
                + "moretones, sangrado o mareos, parar y consultar al médico.");
        AVISOS.put("INFECCION_RESPIRATORIA", "Gripe, COVID o bronquitis: volver recién sin fiebre por 24 horas sin "
                + "antifebriles y sin síntomas de pecho (tos fuerte, falta de aire). Empezar suave y subir la intensidad a lo "
                + "largo de una semana o más. Si aparece dolor de pecho, palpitaciones, falta de aire o un cansancio fuera de "
                + "lo común, parar y consultar al médico.");
        AVISOS.put("GARGANTA", "Faringitis o amigdalitis: no entrenar con fiebre. Si es bacteriana, deja de contagiar a las 12 "
                + "a 24 horas de empezar el antibiótico; mientras tanto, botella y toalla propias. Volver de a poco.");
        AVISOS.put("OIDO", "Otitis o sinusitis: no nadar ni bucear hasta que el médico lo autorice (suele ser una semana o "
                + "más); al volver al agua, tapones y secar bien los oídos. Sin fiebre, actividad suave fuera del agua.");
        AVISOS.put("GASTROENTERITIS", "Gastroenteritis: volver cuando pasen 48 horas sin vómitos ni diarrea, sin fiebre, "
                + "comiendo normalmente y bien hidratado. Los primeros días, intensidad baja y mucha agua. Contagia: lavado "
                + "de manos y limpiar el equipo después de usarlo.");
        AVISOS.put("VARICELA", "Varicela: contagia hasta que todas las lesiones están en costra (suele ser a los 7 a 10 días): "
                + "hasta entonces no puede venir al gimnasio ni usar la pileta. Es más riesgosa para embarazadas y personas "
                + "con las defensas bajas.");
        AVISOS.put("CONJUNTIVITIS", "Conjuntivitis: no usar la pileta mientras dure. Toalla propia, no tocarse los ojos y "
                + "limpiar el equipo después de usarlo. La bacteriana deja de contagiar a las 24 horas de empezar el "
                + "tratamiento; la viral, cuando pasan los síntomas.");
        AVISOS.put("MIGRANA", "Migraña: durante una crisis no entrenar. Al volver, evitar los esfuerzos muy intensos y el "
                + "calor, hidratarse y sostener una rutina pareja (los picos de intensidad pueden desencadenarla). Si empieza "
                + "el dolor durante el ejercicio, parar.");
        AVISOS.put("INFECCION_URINARIA", "Infección urinaria: no entrenar con fiebre o dolor. Tomar mucha agua; sin "
                + "síntomas puede volver a su rutina.");
        AVISOS.put("MONONUCLEOSIS", "Mononucleosis: el bazo se agranda y puede romperse con un golpe o un esfuerzo: nada de "
                + "deportes de contacto ni cargas pesadas por al menos 3 a 4 semanas desde que empezó, y volver con el alta "
                + "médica.");
        AVISOS.put("IMPACTO", "Sin impacto: no indicar saltos, carrera ni pliometría (el catálogo de musculación no los "
                + "incluye, pero tampoco agregarlos como calentamiento).");
    }

    // Una parte que dice que NO hay algo. "^SIN ..." solo con estas palabras: "Sin impacto" es una indicación.
    private static final Pattern NEGACION = Pattern.compile(
            "^SIN (ANTECEDENTES|EVIDENCIA|SIGNOS|PATOLOG|ALTERAC|LESION|HALLAZGO|CARDIOPATIA|ENFERMEDAD|SINTOMAS|PROBLEMAS"
                    + "|RESTRICCION|LIMITACION|INDICACION|CONTRAINDICACION)"
                    + "|\\bNORMAL(ES)?\\b|SIN ALTERACION|SIN PATOLOGI|SIN HALLAZGOS|NO PRESENTA|NO REFIERE|\\bNIEGA\\b|NO HAY\\b"
                    + "|DESCARTAD|\\bNEGATIV|^NINGUNA?\\b");
    // Una parte que es una indicación del médico (qué hacer o evitar), no una patología
    private static final Pattern INDICACION = Pattern.compile(
            "^(EVITAR|EVITE|NO (REALIZAR|HACER|LEVANTAR|CARGAR|SALTAR|CORRER|PRACTICAR|DEBE)|PROHIBID|CONTRAINDICAD"
                    + "|LIMITAR|RESTRINGIR|PRIORIZAR|PREFERIR|REALIZAR|TENER|CONTROLAR|CONTROL\\b|PROGRESAR|REPOSO"
                    + "|SIN (IMPACTO|SALTOS|CARGAS?|PESO))");
    // Partes: comas, punto y coma, puntos, dos puntos y " - " (con espacios: "L4-L5" y "Wolff-Parkinson" no se parten)
    private static final Pattern SEPARADOR = Pattern.compile("\\s+-\\s+|[,;.:]");
    // Uniones dentro de una parte, para saber hasta dónde llega una negación
    private static final Pattern UNION = Pattern.compile("\\s(CON|Y|E|PERO|AUNQUE)\\s");
    private static final Pattern VUELTA = Pattern.compile("\\s(PERO|AUNQUE)\\s");
    private static final Pattern DESCARTE_SINGULAR = Pattern.compile("(DESCARTAD[AO]|NEGATIV[AO])\\b");
    // Lo que se describe es un examen o una parte del cuerpo sana, no una patología: "Examen cardiovascular con
    // resultado normal", "Rodilla derecha con movilidad normal"
    private static final Pattern ES_UN_EXAMEN = Pattern.compile(
            "^(EXAMEN|EXPLORACION|AUSCULTACION|ECG|ELECTROCARDIOGRAMA|ERGOMETRIA|ECOCARDIOGRAMA|ECODOPPLER|RADIOGRAFIA|RX"
                    + "|RESONANCIA|RMN|TAC|TOMOGRAFIA|ESTUDIOS?|LABORATORIO|ANALISIS|EVALUACION|FUNCION|MOVILIDAD|PRESION"
                    + "|TENSION|FRECUENCIA|RUIDOS|PULSOS|REFLEJOS|APARATO|SISTEMA|PRUEBA|TEST)\\b"
                    + "|^(AMBAS? |LAS? |LOS? |EL )?(COLUMNA( (CERVICAL|DORSAL|LUMBAR))?|RODILLAS?|HOMBROS?|CADERAS?"
                    + "|TOBILLOS?|CODOS?|MUNECAS?|CUELLO|ESPALDA|CORAZON)( (DERECH[AO]S?|IZQUIERD[AO]S?|BILATERAL))?$");

    private ZonasDelCuerpo() {
    }

    private static void zona(String etiqueta, String patron) {
        ZONAS.put(etiqueta, Pattern.compile(patron));
    }

    private static void condicion(String etiqueta, String patron) {
        CONDICIONES.put(etiqueta, Pattern.compile(patron));
    }

    private static void movimiento(String etiqueta, String patron) {
        MOVIMIENTOS.put(etiqueta, Pattern.compile(patron));
    }

    /**
     * Las etiquetas que corresponden a una patología o indicación: "Hernia de disco L4-L5" → LUMBAR;
     * "Evitar peso muerto y cargas axiales" → CARGA_AXIAL; "Sin antecedentes cardíacos" → ninguna.
     */
    public static Set<String> de(String texto) {
        Set<String> etiquetas = new LinkedHashSet<>();
        if (texto == null || texto.isBlank()) {
            return etiquetas;
        }
        for (String parte : SEPARADOR.split(normalizar(texto))) {
            for (String p : afirmado(parte.strip())) {
                MOVIMIENTOS.forEach((etiqueta, patron) -> {
                    if (patron.matcher(p).find()) {
                        etiquetas.add(etiqueta);
                    }
                });
                if (!INDICACION.matcher(p).find()) {
                    ZONAS.forEach((etiqueta, patron) -> {
                        if (patron.matcher(p).find()) {
                            etiquetas.add(etiqueta);
                        }
                    });
                }
            }
        }
        return etiquetas;
    }

    /** Las etiquetas de movimiento de una indicación ("Evitar cargas axiales" → CARGA_AXIAL); vacío si no tiene. */
    public static Set<String> movimientosDe(String indicacion) {
        Set<String> etiquetas = new LinkedHashSet<>();
        if (indicacion == null || indicacion.isBlank()) {
            return etiquetas;
        }
        for (String parte : SEPARADOR.split(normalizar(indicacion))) {
            for (String p : afirmado(parte.strip())) {
                MOVIMIENTOS.forEach((etiqueta, patron) -> {
                    if (patron.matcher(p).find()) {
                        etiquetas.add(etiqueta);
                    }
                });
            }
        }
        return etiquetas;
    }

    /**
     * Lo que una parte afirma, sacando lo que niega. La negación alcanza a lo suyo, no a toda la frase:
     * "Escoliosis con ECG normal" afirma la escoliosis (lo normal es el ECG), "Hernia de disco L4-L5 con Lasègue
     * negativo" afirma la hernia e "Hipertensión arterial y diabetes descartada" afirma la hipertensión. En cambio
     * "Auscultación cardíaca y respiratoria normal", "Rodilla sin alteraciones" e "Hipertensión y diabetes
     * descartadas" no afirman nada. Ante la duda se afirma: un aviso de más se descarta mirando el certificado; uno
     * de menos deja pasar un ejercicio contraindicado.
     */
    static List<String> afirmado(String parte) {
        if (parte.isEmpty()) {
            return List.of();
        }
        Matcher negacion = NEGACION.matcher(parte);
        if (!negacion.find()) {
            return List.of(parte);
        }
        List<String> afirmado = new ArrayList<>();
        // Lo que viene antes del negador: la última unión ("con", "y", "pero"...) separa lo afirmado de lo negado
        String antes = parte.substring(0, negacion.start());
        Matcher union = UNION.matcher(antes);
        int inicioUnion = -1;
        int finUnion = -1;
        String palabra = null;
        while (union.find()) {
            inicioUnion = union.start();
            finUnion = union.end();
            palabra = union.group(1);
        }
        if (inicioUnion > 0) {
            String previo = antes.substring(0, inicioUnion).strip();
            // Lo negado tiene que tener su propio sujeto ("ECG normal"): en "... y sin alteraciones" niega todo
            boolean sujetoPropio = !antes.substring(finUnion).isBlank();
            // Con "y", solo un diagnóstico descartado en singular ("y diabetes descartada"): "cardíaca y respiratoria
            // normal" o "hipertensión y diabetes descartadas" hablan de las dos cosas
            boolean alcanceCorto = !palabra.equals("Y") && !palabra.equals("E")
                    || DESCARTE_SINGULAR.matcher(parte.substring(negacion.start())).lookingAt();
            if (sujetoPropio && alcanceCorto && !previo.isEmpty() && !NEGACION.matcher(previo).find()
                    && !ES_UN_EXAMEN.matcher(previo).find()) {
                afirmado.add(previo);
            }
        }
        // Lo que viene después de un "pero" o "aunque" ya no está negado: "ECG normal pero con escoliosis"
        Matcher vuelta = VUELTA.matcher(parte);
        if (vuelta.find(negacion.end())) {
            afirmado.addAll(afirmado(parte.substring(vuelta.end()).strip()));
        }
        return afirmado;
    }

    /**
     * true si la patología o indicación choca con la contraindicación. Para las etiquetas que el diccionario conoce
     * decide el diccionario ("Condromalacia rotuliana" con RODILLA; "Hernia de disco" NO con HERNIA, que es la
     * abdominal; "Rodilla sin alteraciones" no marca nada). Para una etiqueta nueva del gimnasio, alcanza con que el
     * texto la mencione ("Fractura de mano" con MANO).
     */
    public static boolean coincide(String patologia, String contraindicacion) {
        String p = normalizar(patologia == null ? "" : patologia);
        String c = normalizar(contraindicacion == null ? "" : contraindicacion);
        if (p.isEmpty() || c.isEmpty()) {
            return false;
        }
        return conocidas().contains(c) ? de(patologia).contains(c) : p.contains(c);
    }

    /** Las etiquetas que el diccionario conoce: zonas, condiciones y movimientos. */
    public static Set<String> conocidas() {
        Set<String> todas = new LinkedHashSet<>(ZONAS.keySet());
        todas.addAll(MOVIMIENTOS.keySet());
        return todas;
    }

    /** Solo las de movimiento (CARGA_AXIAL, SOBRE_CABEZA...). */
    public static Set<String> movimientos() {
        return MOVIMIENTOS.keySet();
    }

    /** La recomendación general de una etiqueta (ASMA, CARDIACO, DENGUE...), o null si no tiene. */
    public static String aviso(String etiqueta) {
        return AVISOS.get(etiqueta);
    }

    /**
     * Las condiciones de una patología que no marcan ejercicios pero tienen un aviso: "Dengue sin signos de alarma" →
     * DENGUE; "Sin antecedentes de dengue" → ninguna. Se leen igual que las zonas (por partes y sin lo negado).
     */
    public static Set<String> condicionesDe(String texto) {
        Set<String> etiquetas = new LinkedHashSet<>();
        if (texto == null || texto.isBlank()) {
            return etiquetas;
        }
        for (String parte : SEPARADOR.split(normalizar(texto))) {
            for (String p : afirmado(parte.strip())) {
                if (!INDICACION.matcher(p).find()) {
                    CONDICIONES.forEach((etiqueta, patron) -> {
                        if (patron.matcher(p).find()) {
                            etiquetas.add(etiqueta);
                        }
                    });
                }
            }
        }
        return etiquetas;
    }

    /** Los avisos de una patología: los de sus zonas (ASMA, TOBILLO...) y los de sus condiciones (DENGUE...). */
    public static List<String> avisosDe(String patologia) {
        Set<String> etiquetas = new LinkedHashSet<>(de(patologia));
        etiquetas.addAll(condicionesDe(patologia));
        return etiquetas.stream().map(AVISOS::get).filter(a -> a != null).toList();
    }

    static String normalizar(String texto) {
        return Normalizer.normalize(texto.trim(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase();
    }
}
