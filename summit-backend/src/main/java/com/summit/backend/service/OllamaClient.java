package com.summit.backend.service;

// Jackson: la librería de JSON que ya trae Spring Boot. JsonNode representa un JSON ya leído (un árbol de nodos)
// y ObjectMapper convierte entre objetos Java y texto JSON. No hizo falta agregar ninguna dependencia nueva.
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
// Lombok: @Slf4j genera automáticamente el campo "log" para escribir mensajes en la consola del servidor.
import lombok.extern.slf4j.Slf4j;
// @Value: lee valores de application.properties (summit.ia.*) y los inyecta en el constructor.
import org.springframework.beans.factory.annotation.Value;
// @Service: le indica a Spring que esta clase es un componente que debe crear una sola vez y compartir.
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
// HttpClient: el cliente HTTP que viene incluido en Java 11+. Se eligió en lugar de librerías externas
// (RestTemplate, WebClient, OkHttp) porque permite fijar tiempos de espera de forma simple y no suma dependencias.
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
// Semaphore: una "barrera" de concurrencia que limita cuántos hilos pueden entrar a la vez a una sección de código.
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * ADAPTADOR HACIA LA IA LOCAL (Ollama).
 *
 * <p>
 * <b>Qué es Ollama:</b> un programa que corre en la misma computadora del
 * gimnasio y "sirve" modelos de
 * lenguaje a través de una API HTTP en
 * http://localhost:11434. El backend le
 * habla igual que un navegador le habla a un servidor web: le manda un pedido
 * JSON y recibe una respuesta JSON.
 * </p>
 *
 * <p>
 * <b>Dos modelos:</b> uno con visión (summit.ia.modelo, por defecto qwen3-vl:2b-instruct) que lee el
 * certificado desde la imagen, y uno solo de texto, más liviano y rápido (summit.ia.modelo-texto, por defecto
 * qwen2.5:1.5b), que completa las patologías y las indicaciones a partir del texto del OCR. Los dos se eligieron
 * midiendo con 120 aptos de prueba en una PC de 8 GB sin placa de video.
 * </p>
 *
 * <p>
 * <b>Por qué una clase aparte:</b> toda la comunicación con la IA está
 * concentrada acá (patrón "adaptador").
 * El resto del sistema (AsistenteIaService) no sabe que existe Ollama: solo
 * llama a {@link #generarJson}.
 * Si mañana se cambia de proveedor o de forma de conexión, se modifica
 * únicamente esta clase.
 * </p>
 *
 * <p>
 * <b>Por qué local:</b> los certificados médicos son datos de salud (Ley
 * 25.326). Al usar un modelo que corre
 * en el propio equipo, esos datos nunca se envían a servicios externos ni
 * requieren internet.
 * </p>
 *
 * <p>
 * <b>Tolerancia a fallos:</b> si Ollama no está corriendo, cualquier error se
 * convierte en
 * {@link IaNoDisponibleException}, que el controlador traduce a HTTP 503 con un
 * mensaje claro.
 * El resto del sistema (socios, caja, clases...) sigue funcionando normalmente.
 * </p>
 */
@Service
@Slf4j
public class OllamaClient {

    // Convierte el pedido (un Map de Java) a texto JSON y lee la respuesta de
    // Ollama. Lo provee Spring.
    private final ObjectMapper mapper;
    // Dirección del servidor de Ollama (summit.ia.url). Por defecto
    // http://localhost:11434.
    private final String url;
    // Nombre del modelo con visión (summit.ia.modelo), por ejemplo "qwen3-vl:2b-instruct". Se
    // puede cambiar sin tocar código.
    private final String modelo;
    // Modelo solo de texto (summit.ia.modelo-texto), por ejemplo "qwen2.5:1.5b": lee el texto del OCR.
    private final String modeloTexto;
    // Penalización por repetir texto (summit.ia.penalizacion-repeticion) en el modelo con visión. Un modelo chico
    // a veces repite la misma frase hasta llenar la respuesta (pasó con qwen3-vl:2b en "señales de alerta");
    // 1.15 lo evita. 0 = no se envía.
    private final double penalizacionRepeticion;
    // Cuánto espera un pedido a que termine el anterior (summit.ia.espera-turno-segundos).
    private final long esperaTurnoSegundos;
    // Tiempo máximo de espera de una respuesta (summit.ia.timeout-segundos). Un
    // análisis de imagen tarda 20-60 s,
    // por eso el límite es generoso (180 s): si se supera, se avisa en lugar de
    // dejar al usuario esperando para siempre.
    private final Duration timeout;
    // Cuánto tiempo mantiene Ollama el modelo cargado en RAM tras responder (summit.ia.keep-alive, ej. "10m" o "0").
    private final String keepAlive;
    // Interruptor general (summit.ia.habilitada): permite apagar la IA desde la
    // configuración sin recompilar.
    private final boolean habilitada;
    // Cliente HTTP reutilizable. connectTimeout(3 s): si Ollama no está corriendo,
    // la conexión falla rápido
    // (3 segundos) en lugar de esperar el timeout completo de la respuesta.
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    // Un pedido por vez: el modelo ocupa buena parte de la memoria (y, sin placa de video, todo el procesador).
    // Semaphore(1) = un solo "permiso". Dos análisis simultáneos competirían por los mismos recursos y
    // podrían volverse muy lentos o fallar por falta de memoria. Las lecturas se completan en segundo plano,
    // así que un pedido espera su turno (hasta summit.ia.espera-turno-segundos) en lugar de fallar enseguida.
    private final Semaphore turno = new Semaphore(1);

    /**
     * Spring llama a este constructor automáticamente y le pasa los valores de
     * application.properties.
     * La sintaxis "${clave:valorPorDefecto}" usa el valor por defecto si la
     * propiedad no está definida.
     */
    public OllamaClient(ObjectMapper mapper,
            @Value("${summit.ia.url}") String url,
            @Value("${summit.ia.modelo}") String modelo,
            @Value("${summit.ia.modelo-texto:qwen2.5:1.5b}") String modeloTexto,
            @Value("${summit.ia.timeout-segundos:180}") long timeoutSegundos,
            @Value("${summit.ia.penalizacion-repeticion:1.15}") double penalizacionRepeticion,
            @Value("${summit.ia.espera-turno-segundos:120}") long esperaTurnoSegundos,
            @Value("${summit.ia.keep-alive:10m}") String keepAlive,
            @Value("${summit.ia.habilitada:true}") boolean habilitada) {
        this.mapper = mapper;
        // Se quita la barra final (si la hay) para que al concatenar "/api/generate" no
        // quede "//api/generate".
        this.url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.modelo = modelo;
        this.modeloTexto = modeloTexto;
        this.timeout = Duration.ofSeconds(timeoutSegundos);
        this.penalizacionRepeticion = penalizacionRepeticion;
        this.esperaTurnoSegundos = esperaTurnoSegundos;
        this.keepAlive = (keepAlive == null || keepAlive.isBlank()) ? "10m" : keepAlive.strip();
        this.habilitada = habilitada;
    }

    /**
     * Resultado de consultar si la IA se puede usar.
     * Es un "record" (Java 16+): una clase inmutable que solo transporta datos;
     * Java genera solo
     * el constructor, los getters, equals y toString. Se envía tal cual al frontend
     * como JSON:
     * {"disponible": true, "modelo": "qwen3-vl:2b-instruct", "motivo": null}.
     */
    public record Estado(boolean disponible, String modelo, String motivo) {
    }

    /**
     * Excepción propia para cualquier problema con la IA (Ollama apagado, modelo
     * faltante, demora, respuesta rota).
     * Extiende RuntimeException para no obligar a declararla en cada método. Tener
     * un tipo propio permite que
     * el controlador la distinga de un error de datos (400) y responda 503
     * "servicio no disponible".
     */
    public static class IaNoDisponibleException extends RuntimeException {
        public IaNoDisponibleException(String mensaje) {
            super(mensaje);
        }
    }

    // Lo usa AsistenteIaService para informar en la respuesta qué modelo hizo el
    // análisis.
    public String getModelo() {
        return modelo;
    }

    public String getModeloTexto() {
        return modeloTexto;
    }

    public boolean isHabilitada() {
        return habilitada;
    }

    /** true si Ollama responde y tiene descargado el modelo de texto (si no, se usa el de visión). */
    public boolean textoDisponible() {
        if (!habilitada) {
            return false;
        }
        try {
            return tieneModelo(modeloTexto);
        } catch (IOException | JacksonException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // GET /api/tags lista los modelos descargados: {"models": [{"name": "qwen2.5:1.5b", "model": ...}, ...]}.
    // Se compara "name" y "model" porque según la versión de Ollama viene en uno u otro campo.
    private boolean tieneModelo(String nombre) throws IOException, InterruptedException {
        HttpRequest pedido = HttpRequest.newBuilder(URI.create(url + "/api/tags"))
                .timeout(Duration.ofSeconds(3)).GET().build();
        JsonNode modelos = mapper.readTree(http.send(pedido, HttpResponse.BodyHandlers.ofString()).body()).path("models");
        for (JsonNode m : modelos) {
            if (nombre.equals(m.path("name").asText()) || nombre.equals(m.path("model").asText())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Si el asistente se puede usar: Ollama responde y tiene descargado el modelo
     * configurado.
     *
     * <p>
     * La página lo consulta una vez para decidir si habilita los botones de IA y,
     * si no,
     * mostrar el motivo (por ejemplo "Ollama no está corriendo").
     * </p>
     */
    public Estado estado() {
        // 1) Interruptor de configuración apagado: ni siquiera se intenta conectar.
        if (!habilitada) {
            return new Estado(false, modelo, "El asistente de IA está deshabilitado en la configuración");
        }
        try {
            // 2) Se busca el modelo configurado entre los descargados (consulta liviana, 3 s como máximo).
            if (tieneModelo(modelo)) {
                return new Estado(true, modelo, null);
            }
            // 3) Ollama está, pero el modelo no: se indica el comando exacto para
            // descargarlo.
            return new Estado(false, modelo, "Falta descargar el modelo " + modelo + " (ollama pull " + modelo + ")");
        } catch (IOException | JacksonException e) {
            // No se pudo conectar: lo más común es que no se haya ejecutado "ollama serve".
            return new Estado(false, modelo, "Ollama no está corriendo en " + url);
        } catch (InterruptedException e) {
            // Buena práctica de Java: si un hilo es interrumpido, se vuelve a marcar la
            // interrupción
            // para que quien lo administra (el servidor) se entere.
            Thread.currentThread().interrupt();
            return new Estado(false, modelo, "Se interrumpió la consulta a Ollama");
        }
    }

    /**
     * Le pide al modelo una respuesta JSON que cumpla el esquema (salida
     * estructurada de Ollama).
     *
     * <p>
     * <b>Salida estructurada:</b> además de las instrucciones (prompt), se le envía
     * a Ollama un JSON Schema
     * en el campo "format". Ollama restringe la generación del modelo token por
     * token para que la respuesta
     * cumpla ese esquema (técnica de "decodificación restringida"). Así la
     * respuesta SIEMPRE es un JSON
     * con los campos esperados y, si el esquema tiene una lista cerrada ("enum"),
     * el modelo no puede
     * inventar valores fuera de ella.
     * </p>
     *
     * @param prompt   las instrucciones en lenguaje natural (las arma
     *                 AsistenteIaService)
     * @param imagenes PNG o JPG en base64; vacía si el pedido es solo texto
     * @param esquema  el JSON Schema que debe cumplir la respuesta
     * @return la respuesta del modelo ya convertida en un árbol JSON listo para
     *         leer
     */
    public JsonNode generarJson(String prompt, List<String> imagenes, Map<String, Object> esquema) {
        Map<String, Object> opciones = new LinkedHashMap<>();
        // temperature 0 = respuestas deterministas: ante el mismo certificado, la misma lectura.
        // Para extraer datos se quiere precisión, no creatividad.
        opciones.put("temperature", 0);
        if (penalizacionRepeticion > 0) {
            opciones.put("repeat_penalty", penalizacionRepeticion);
            opciones.put("repeat_last_n", 256);
        }
        opciones.put("num_predict", 1200);   // tope de seguridad por si igual repite
        return generar(modelo, prompt, imagenes, esquema, opciones);
    }

    /**
     * Lo mismo con el modelo solo de texto (summit.ia.modelo-texto): para leer el texto que sacó el OCR.
     * Mismas opciones con que se midió: contexto de 4096 y respuesta de hasta 400 tokens.
     */
    public JsonNode generarJsonTexto(String prompt, Map<String, Object> esquema) {
        return generar(modeloTexto, prompt, List.of(), esquema,
                Map.of("temperature", 0, "num_ctx", 4096, "num_predict", 400));
    }

    private JsonNode generar(String modeloUsado, String prompt, List<String> imagenes, Map<String, Object> esquema,
                             Map<String, Object> opciones) {
        if (!habilitada) {
            throw new IaNoDisponibleException("El asistente de IA está deshabilitado en la configuración");
        }
        // Las lecturas corren en segundo plano: si hay otro pedido en curso, se espera el turno
        // (con un límite, para no quedar trabado si algo falla).
        try {
            if (!turno.tryAcquire(esperaTurnoSegundos, TimeUnit.SECONDS)) {
                throw new IaNoDisponibleException(
                        "El asistente de IA está procesando otro pedido: probá de nuevo en unos segundos");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IaNoDisponibleException("Se interrumpió el pedido al asistente de IA");
        }
        try {
            // Cuerpo del pedido a Ollama. Se usa LinkedHashMap para conservar el orden de
            // las claves (solo legibilidad).
            Map<String, Object> cuerpo = new LinkedHashMap<>();
            cuerpo.put("model", modeloUsado); // qué modelo usar
            cuerpo.put("prompt", prompt); // las instrucciones
            if (!imagenes.isEmpty()) {
                // Para modelos con visión (gemma4 lo es), las imágenes viajan en base64 en el
                // campo "images".
                cuerpo.put("images", imagenes);
            }
            cuerpo.put("format", esquema); // el JSON Schema: obliga al modelo a responder con esa estructura
            cuerpo.put("stream", false); // la respuesta completa de una vez (no palabra por palabra)
            cuerpo.put("think", false); // sin razonamiento previo: responde mucho más rápido
            cuerpo.put("keep_alive", keepAlive); // cuánto queda el modelo en RAM para el próximo pedido (summit.ia.keep-alive)
            cuerpo.put("options", opciones);

            // POST /api/generate: el endpoint de Ollama para generar una respuesta a partir
            // de un prompt.
            HttpRequest pedido = HttpRequest.newBuilder(URI.create(url + "/api/generate"))
                    .timeout(timeout) // máximo 180 s esperando la respuesta
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(cuerpo)))
                    .build();
            // Envío sincrónico: el hilo espera la respuesta. Es lo adecuado porque el
            // usuario está esperando el resultado.
            HttpResponse<String> respuesta = http.send(pedido, HttpResponse.BodyHandlers.ofString());
            JsonNode datos = mapper.readTree(respuesta.body());
            if (respuesta.statusCode() != 200) {
                // Ollama respondió con error (por ejemplo, modelo inexistente o incompatible):
                // se registra en el log
                // del servidor para diagnóstico y se informa al usuario.
                log.warn("Ollama respondió {}: {}", respuesta.statusCode(), datos.path("error").asText());
                throw new IaNoDisponibleException("El modelo de IA no pudo procesar el pedido: "
                        + datos.path("error").asText("error desconocido"));
            }
            // Ollama devuelve {"response": "<texto>", ...}. Como pedimos formato JSON, ese
            // texto ES un JSON:
            // se lo vuelve a leer para devolver un árbol de nodos que AsistenteIaService
            // puede recorrer.
            return mapper.readTree(datos.path("response").asText());
        } catch (JacksonException e) {
            // En Jackson 3 los errores de JSON no son IOException: una respuesta cortada (el modelo llegó al tope de
            // largo) o que no es JSON llegaba al usuario como "error interno". Se informa como cualquier falla de la IA.
            log.warn("La respuesta de Ollama no es un JSON válido", e);
            throw new IaNoDisponibleException("La respuesta del asistente de IA no se pudo leer: probá de nuevo");
        } catch (HttpTimeoutException e) {
            // Se superó summit.ia.timeout-segundos.
            throw new IaNoDisponibleException("El asistente de IA tardó demasiado en responder");
        } catch (ConnectException e) {
            // No hay nada escuchando en el puerto de Ollama.
            throw new IaNoDisponibleException("Ollama no está corriendo en " + url);
        } catch (IOException e) {
            // Cualquier otro problema de red o un JSON que no se pudo leer.
            log.warn("Error al hablar con Ollama", e);
            throw new IaNoDisponibleException("La respuesta del asistente de IA no se pudo leer: probá de nuevo");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IaNoDisponibleException("Se interrumpió el pedido al asistente de IA");
        } finally {
            // finally se ejecuta SIEMPRE (haya error o no): garantiza que el permiso se
            // libere y que el
            // asistente no quede "ocupado para siempre" después de un fallo.
            turno.release();
        }
    }

    /**
     * Le pide a Ollama descargar de la RAM los modelos de SUMMIT que estén actualmente en memoria (keep_alive: 0).
     * Se usa al cancelar un análisis para recuperar enseguida la RAM que ocupaba el modelo sin esperar al keep_alive.
     * Consulta primero /api/ps para enviar keep_alive: 0 únicamente sobre modelos ya cargados (nunca carga uno nuevo).
     */
    public void descargarModelosCargados() {
        if (!habilitada) {
            return;
        }
        try {
            if (!turno.tryAcquire(5, TimeUnit.SECONDS)) {
                return; // hay otro análisis usando Ollama en este momento
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        try {
            HttpRequest consulta = HttpRequest.newBuilder(URI.create(url + "/api/ps"))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<String> ps = http.send(consulta, HttpResponse.BodyHandlers.ofString());
            if (ps.statusCode() != 200) {
                return;
            }
            JsonNode enMemoria = mapper.readTree(ps.body()).path("models");
            for (JsonNode m : enMemoria) {
                if (mismoModelo(modelo, m) || mismoModelo(modeloTexto, m)) {
                    String nombreCargado = m.path("model").asText(m.path("name").asText(""));
                    if (nombreCargado.isBlank()) {
                        continue;
                    }
                    Map<String, Object> cuerpo = Map.of("model", nombreCargado, "keep_alive", 0);
                    HttpRequest descarga = HttpRequest.newBuilder(URI.create(url + "/api/generate"))
                            .timeout(Duration.ofSeconds(10))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(cuerpo)))
                            .build();
                    http.send(descarga, HttpResponse.BodyHandlers.discarding());
                    log.info("Modelo de IA {} descargado de la RAM tras cancelar el análisis", nombreCargado);
                }
            }
        } catch (IOException | JacksonException e) {
            log.debug("No se pudo descargar el modelo de Ollama de la RAM", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            turno.release();
        }
    }

    private static boolean mismoModelo(String configurado, JsonNode nodo) {
        if (configurado == null || configurado.isBlank()) {
            return false;
        }
        String name = nodo.path("name").asText("");
        String model = nodo.path("model").asText("");
        String conLatest = configurado.contains(":") ? configurado : configurado + ":latest";
        return configurado.equals(name) || configurado.equals(model)
                || conLatest.equals(name) || conLatest.equals(model);
    }
}
