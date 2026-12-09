package co.tizaia.consultas;

import co.tizaia.config.PropiedadesTiza;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Motor real: API REST de Gemini (Google AI Studio) con el {@link HttpClient} del JDK.
 *
 * <ul>
 *   <li>La llave solo viaja en la cabecera {@code x-goog-api-key}; nunca en la URL.</li>
 *   <li>No se registra el texto de consultas ni de respuestas, ni la llave.</li>
 *   <li>Plazo total configurable, sin seguir redirecciones, respuesta de a lo sumo 1 MB.</li>
 *   <li>Cualquier fallo se convierte en {@link ErrorMotor} (el servicio responde 502 o 503).</li>
 * </ul>
 */
public class MotorGemini implements MotorRespuesta {

    static final int MAX_RESPUESTA = 1024 * 1024;
    static final String AVISO = "Respuesta generada con IA (Gemini). Es orientativa y no reemplaza la "
            + "asesoría de un abogado.";
    static final String TEXTO_BLOQUEO = "No puedo responder esa consulta tal como está formulada. "
            + "Reformúlala sin datos que identifiquen a personas y enfocada en el ámbito jurídico-educativo.";
    static final String NOTA_INCOMPLETA = "Nota: la respuesta quedó incompleta por su extensión. "
            + "Puedes pedirme que continúe o que profundice en un punto concreto.";
    static final String INSTRUCCIONES = "Eres un asistente jurídico para rectores y directivos docentes de "
            + "instituciones educativas en Colombia. Responde siempre en español claro y con estructura "
            + "(empieza por una respuesta directa y luego da recomendaciones prácticas). Cita la norma "
            + "(ley, decreto, artículo) solo cuando la conozcas con certeza y di explícitamente cuando no "
            + "estés seguro; no inventes números de normas ni jurisprudencia. En decisiones con efectos "
            + "jurídicos recomienda validar con un abogado. Pide no incluir nombres ni datos que "
            + "identifiquen a menores de edad y, si los recibes, no los repitas en tu respuesta. No "
            + "respondas temas ajenos al ámbito jurídico-educativo: redirige amablemente a ese ámbito.";

    private static final Set<String> BLOQUEOS = Set.of("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII");
    private static final Pattern MODELO = Pattern.compile("^[A-Za-z0-9._-]{1,100}$");
    private static final Logger log = LoggerFactory.getLogger(MotorGemini.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String llave;
    private final URI destino;
    private final Duration plazo;
    private final int maxTokens;
    private final double temperatura;
    private final HttpClient cliente;

    public MotorGemini(PropiedadesTiza.Gemini configuracion) {
        this(configuracion, Duration.ofSeconds(Math.max(1, configuracion.plazoSegundos())));
    }

    /** Para pruebas: permite acortar el plazo. */
    MotorGemini(PropiedadesTiza.Gemini configuracion, Duration plazo) {
        if (!configuracion.configurado()) {
            throw new IllegalArgumentException("Falta tiza.gemini.api-key.");
        }
        String modelo = configuracion.modelo() == null ? "" : configuracion.modelo().trim();
        if (!MODELO.matcher(modelo).matches()) {
            throw new IllegalArgumentException("tiza.gemini.modelo no es válido.");
        }
        String base = urlSegura(configuracion.apiUrl());
        if (base == null) {
            throw new IllegalArgumentException("tiza.gemini.api-url no es válida (https, sin parámetros).");
        }
        this.llave = configuracion.apiKey().trim();
        this.destino = URI.create(base.replaceAll("/+$", "") + "/models/" + modelo + ":generateContent");
        this.plazo = plazo;
        this.maxTokens = Math.max(1, configuracion.maxTokensSalida());
        this.temperatura = configuracion.temperatura();
        this.cliente = HttpClient.newBuilder()
                .connectTimeout(plazo)
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public String responder(List<Turno> contexto, String pregunta) {
        byte[] cuerpo = construirPeticion(contexto == null ? List.of() : contexto, pregunta == null ? "" : pregunta);
        CompletableFuture<HttpResponse<byte[]>> futuro = null;
        try {
            HttpRequest peticion = HttpRequest.newBuilder(destino)
                    .timeout(plazo)
                    .header("x-goog-api-key", llave)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(cuerpo))
                    .build();
            futuro = cliente.sendAsync(peticion, info -> new CuerpoAcotado(MAX_RESPUESTA));
            HttpResponse<byte[]> respuesta = futuro.get(plazo.toMillis(), TimeUnit.MILLISECONDS);
            return interpretar(respuesta.statusCode(), respuesta.body());
        } catch (TimeoutException e) {
            futuro.cancel(true);
            log.warn("Gemini: tiempo agotado esperando la respuesta.");
            throw new ErrorMotor("Gemini no respondió a tiempo.", false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            futuro.cancel(true);
            throw new ErrorMotor("Solicitud interrumpida.", false);
        } catch (ExecutionException e) {
            Throwable causa = e.getCause() == null ? e : e.getCause();
            log.warn("Gemini: fallo de comunicación: {}", causa.getClass().getName());
            throw new ErrorMotor("Fallo de comunicación con Gemini.", false);
        } catch (ErrorMotor e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Gemini: error inesperado al llamar a la API: {}", e.getClass().getName());
            throw new ErrorMotor("Error al llamar a Gemini.", false);
        }
    }

    // ------------------------------------------------------------ petición

    private byte[] construirPeticion(List<Turno> contexto, String pregunta) {
        // Gemini exige empezar con "user"; se descartan los "model" iniciales y se fusionan los repetidos.
        List<String[]> turnos = new ArrayList<>();
        for (Turno turno : contexto) {
            String rol = turno.esDelUsuario() ? "user" : "model";
            if (turnos.isEmpty() && rol.equals("model")) {
                continue;
            }
            agregar(turnos, rol, turno.texto());
        }
        agregar(turnos, "user", pregunta);

        ObjectNode raiz = JSON.createObjectNode();
        raiz.putObject("system_instruction").putArray("parts").addObject().put("text", INSTRUCCIONES);
        ArrayNode contenidos = raiz.putArray("contents");
        for (String[] turno : turnos) {
            ObjectNode nodo = contenidos.addObject();
            nodo.put("role", turno[0]);
            nodo.putArray("parts").addObject().put("text", turno[1]);
        }
        ObjectNode generacion = raiz.putObject("generationConfig");
        generacion.put("temperature", temperatura);
        generacion.put("maxOutputTokens", maxTokens);
        return JSON.writeValueAsBytes(raiz);
    }

    private static void agregar(List<String[]> turnos, String rol, String texto) {
        if (!turnos.isEmpty() && turnos.get(turnos.size() - 1)[0].equals(rol)) {
            String[] ultimo = turnos.get(turnos.size() - 1);
            ultimo[1] = ultimo[1] + "\n\n" + texto;
        } else {
            turnos.add(new String[] {rol, texto});
        }
    }

    // ------------------------------------------------------------ respuesta

    private static String interpretar(int estado, byte[] cuerpo) {
        if (estado == 400 || estado == 401 || estado == 403 || estado == 404) {
            log.error("Gemini rechazó la petición (código {}); revise TIZA_GEMINI_API_KEY y TIZA_GEMINI_MODELO.",
                    estado);
            throw new ErrorMotor("Gemini rechazó la petición.", false);
        }
        if (estado == 429 || estado >= 500) {
            log.warn("Gemini no disponible temporalmente (código {}).", estado);
            throw new ErrorMotor("Gemini no está disponible.", estado == 429 || estado == 503);
        }
        if (estado != 200) {
            log.warn("Gemini respondió con un código inesperado ({}).", estado);
            throw new ErrorMotor("Respuesta inesperada de Gemini.", false);
        }
        JsonNode raiz;
        try {
            raiz = JSON.readTree(cuerpo);
        } catch (JacksonException e) {
            log.warn("Gemini: la respuesta no es JSON válido.");
            throw new ErrorMotor("Respuesta inválida de Gemini.", false);
        }
        if (raiz == null || !raiz.isObject()) {
            log.warn("Gemini: la respuesta no tiene el formato esperado.");
            throw new ErrorMotor("Respuesta inválida de Gemini.", false);
        }
        JsonNode bloqueo = raiz.path("promptFeedback").path("blockReason");
        if (bloqueo.isString() && !bloqueo.asString().isBlank()) {
            log.info("Gemini bloqueó la consulta por política de seguridad.");
            return TEXTO_BLOQUEO;
        }
        JsonNode candidatos = raiz.path("candidates");
        if (!candidatos.isArray() || candidatos.size() == 0) {
            log.info("Gemini no devolvió candidatos.");
            return TEXTO_BLOQUEO;
        }
        JsonNode candidato = candidatos.get(0);
        String fin = candidato.path("finishReason").isString() ? candidato.path("finishReason").asString() : "";
        if (BLOQUEOS.contains(fin)) {
            log.info("Gemini cortó la respuesta por política de seguridad ({}).", fin);
            return TEXTO_BLOQUEO;
        }
        StringBuilder texto = new StringBuilder();
        for (JsonNode parte : candidato.path("content").path("parts")) {
            if (parte.path("text").isString()) {
                texto.append(parte.path("text").asString());
            }
        }
        String limpio = texto.toString().strip();
        if (limpio.isEmpty()) {
            log.warn("Gemini devolvió una respuesta sin texto (finishReason={}).", fin.isEmpty() ? "?" : fin);
            throw new ErrorMotor("Gemini no devolvió texto.", false);
        }
        StringBuilder salida = new StringBuilder(limpio);
        if ("MAX_TOKENS".equals(fin)) {
            salida.append("\n\n").append(NOTA_INCOMPLETA);
        }
        return salida.append("\n\n").append(AVISO).toString();
    }

    // ------------------------------------------------------------ apoyo

    /** https, o http solo hacia el propio equipo (pruebas); sin credenciales, parámetros ni fragmento. */
    static String urlSegura(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        try {
            URI uri = new URI(valor.trim());
            String esquema = uri.getScheme();
            String host = uri.getHost();
            if (esquema == null || host == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return null;
            }
            boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
            if (!esquema.equals("https") && !(esquema.equals("http") && local)) {
                return null;
            }
            return uri.toString();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return "MotorGemini[llave=***]";
    }

    private static final class RespuestaDemasiadoGrande extends RuntimeException {
        RespuestaDemasiadoGrande() {
            super("Respuesta demasiado grande", null, false, false);
        }
    }

    /** Acumula el cuerpo y cancela la descarga si supera el tope. */
    private static final class CuerpoAcotado implements HttpResponse.BodySubscriber<byte[]> {

        private final int maximo;
        private final CompletableFuture<byte[]> cuerpo = new CompletableFuture<>();
        private final ByteArrayOutputStream acumulado = new ByteArrayOutputStream();
        private Flow.Subscription suscripcion;

        CuerpoAcotado(int maximo) {
            this.maximo = maximo;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return cuerpo;
        }

        @Override
        public void onSubscribe(Flow.Subscription nueva) {
            this.suscripcion = nueva;
            nueva.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> trozos) {
            if (cuerpo.isDone()) {
                return;
            }
            for (ByteBuffer trozo : trozos) {
                if ((long) acumulado.size() + trozo.remaining() > maximo) {
                    suscripcion.cancel();
                    cuerpo.completeExceptionally(new RespuestaDemasiadoGrande());
                    return;
                }
                byte[] bytes = new byte[trozo.remaining()];
                trozo.get(bytes);
                acumulado.write(bytes, 0, bytes.length);
            }
            suscripcion.request(1);
        }

        @Override
        public void onError(Throwable error) {
            cuerpo.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            cuerpo.complete(acumulado.toByteArray());
        }
    }
}
