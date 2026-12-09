package co.tizaia.pagos;

import co.tizaia.config.PropiedadesTiza;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pasarela Wompi, SOLO sandbox. Sin dependencias: {@link HttpClient} del JDK.
 *
 * <ul>
 *   <li>Solo se opera con llave pública {@code pub_test_} y privada {@code prv_test_}; con otras (o sin
 *       ellas) la pasarela queda sin configurar y se avisa en el log sin imprimir ningún valor.</li>
 *   <li>Consulta: 5 s de conexión y 5 s en total (incluida la lectura del cuerpo), sin seguir redirecciones,
 *       respuesta de a lo sumo 64 KB. La llave privada solo viaja en la cabecera {@code Authorization}.</li>
 *   <li>Los secretos no aparecen en logs, excepciones ni URL (salvo la llave pública y la firma de integridad,
 *       que el checkout exige en la URL).</li>
 *   <li>La clase no tiene {@code toString} propio y sus campos secretos son privados.</li>
 * </ul>
 */
@Component
public class WompiPasarela implements PasarelaPago {

    static final int MAX_RESPUESTA = 64 * 1024;
    static final Duration PLAZO = Duration.ofSeconds(5);
    static final int MAX_PROPIEDADES = 20;
    static final String AMBIENTE_PRUEBAS = "test";

    static final Pattern ID = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    private static final Pattern ESTADO = Pattern.compile("^[A-Z_]{1,32}$");
    private static final Pattern MONEDA = Pattern.compile("^[A-Z]{3}$");
    private static final Pattern RUTA = Pattern.compile("^[a-z_]+(\\.[a-z_]+)*$");
    private static final Pattern CHECKSUM = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Set<String> OBLIGATORIAS = Set.of(
            "transaction.id", "transaction.status", "transaction.amount_in_cents");

    private static final Logger log = LoggerFactory.getLogger(WompiPasarela.class);

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private final String llavePublica;
    private final String llavePrivada;
    private final String secretoIntegridad;
    private final String secretoEventos;
    private final String urlApi;
    private final String urlCheckout;
    private final boolean cobro;
    private final boolean eventos;
    private final Duration plazo;
    private final HttpClient cliente;

    @Autowired
    public WompiPasarela(PropiedadesTiza propiedades) {
        this(propiedades.wompi(), PLAZO);
    }

    /** Para pruebas: permite acortar el plazo. */
    WompiPasarela(PropiedadesTiza.Wompi wompi, Duration plazo) {
        this.plazo = plazo;
        this.llavePublica = limpio(wompi.publicKey());
        this.llavePrivada = limpio(wompi.privateKey());
        this.secretoIntegridad = limpio(wompi.integritySecret());
        this.secretoEventos = limpio(wompi.eventsSecret());

        boolean ambienteValido = true;
        if (!llavePublica.isEmpty() && !llavePublica.startsWith("pub_test_")
                || !llavePrivada.isEmpty() && !llavePrivada.startsWith("prv_test_")) {
            ambienteValido = false;
            log.warn("Wompi: solo se admite el sandbox (llaves pub_test_ y prv_test_). "
                    + "Los pagos quedan sin configurar.");
        }
        String api = urlSegura(wompi.apiUrl());
        String checkout = urlSegura(wompi.checkoutUrl());
        if (api == null || checkout == null) {
            log.warn("Wompi: las direcciones de la API o del checkout no son válidas (https, sin parámetros). "
                    + "Los pagos quedan sin configurar.");
        }
        this.urlApi = api == null ? "" : api.replaceAll("/+$", "");
        this.urlCheckout = checkout == null ? "" : checkout;
        this.cobro = ambienteValido && api != null && checkout != null
                && !llavePublica.isEmpty() && !llavePrivada.isEmpty() && !secretoIntegridad.isEmpty();
        this.eventos = ambienteValido && !secretoEventos.isEmpty();
        if (!cobro) {
            log.info("Wompi: checkout y consulta de pagos no disponibles (falta configuración).");
        }
        if (!eventos) {
            log.info("Wompi: webhook no disponible (falta el secreto de eventos o el ambiente no es de pruebas).");
        }
        this.cliente = HttpClient.newBuilder()
                .connectTimeout(plazo)
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public boolean configurada() {
        return cobro;
    }

    @Override
    public boolean eventosConfigurados() {
        return eventos;
    }

    // ------------------------------------------------------------ checkout

    @Override
    public String urlCheckout(SolicitudCheckout solicitud) {
        if (!cobro) {
            throw new IllegalStateException("La pasarela no está configurada.");
        }
        String firma = sha256Hex(solicitud.referencia() + solicitud.montoCentavos() + solicitud.moneda()
                + secretoIntegridad);
        return urlCheckout
                + "?public-key=" + codificar(llavePublica)
                + "&currency=" + codificar(solicitud.moneda())
                + "&amount-in-cents=" + solicitud.montoCentavos()
                + "&reference=" + codificar(solicitud.referencia())
                + "&signature:integrity=" + firma
                + "&redirect-url=" + codificar(solicitud.urlRetorno());
    }

    // ------------------------------------------------------------ consulta

    @Override
    public ResultadoConsulta consultar(String transaccionId) {
        if (transaccionId == null || !ID.matcher(transaccionId).matches()) {
            return ResultadoConsulta.NO_ENCONTRADA;
        }
        if (!cobro) {
            return ResultadoConsulta.NO_DISPONIBLE;
        }
        CompletableFuture<HttpResponse<byte[]>> futuro = null;
        try {
            HttpRequest peticion = HttpRequest.newBuilder(URI.create(urlApi + "/transactions/" + transaccionId))
                    .timeout(plazo)
                    .header("Authorization", "Bearer " + llavePrivada)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            futuro = cliente.sendAsync(peticion, info -> new CuerpoAcotado(MAX_RESPUESTA));
            // Plazo TOTAL (conexión, cabeceras y cuerpo): un servidor que gotea bytes no retiene el hilo.
            HttpResponse<byte[]> respuesta = futuro.get(plazo.toMillis(), TimeUnit.MILLISECONDS);
            return interpretar(respuesta.statusCode(), respuesta.body(), transaccionId);
        } catch (TimeoutException e) {
            futuro.cancel(true);
            log.warn("Wompi: tiempo agotado al consultar una transacción.");
            return ResultadoConsulta.NO_DISPONIBLE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            futuro.cancel(true);
            return ResultadoConsulta.NO_DISPONIBLE;
        } catch (ExecutionException e) {
            log.warn("Wompi: fallo al consultar una transacción: {}", causa(e).getClass().getName());
            return ResultadoConsulta.NO_DISPONIBLE;
        } catch (RuntimeException e) {
            log.warn("Wompi: error al consultar una transacción: {}", e.getClass().getName());
            return ResultadoConsulta.NO_DISPONIBLE;
        }
    }

    private static ResultadoConsulta interpretar(int estado, byte[] cuerpo, String esperado) {
        if (estado == 404) {
            return ResultadoConsulta.NO_ENCONTRADA;
        }
        if (estado != 200) {
            // 3xx (no se siguen), 401/403 (llave rechazada), 5xx: no se sabe nada de la transacción.
            log.warn("Wompi: respuesta inesperada al consultar una transacción (HTTP {}).", estado);
            return ResultadoConsulta.NO_DISPONIBLE;
        }
        try {
            JsonNode datos = JSON.readTree(cuerpo).get("data");
            TransaccionPasarela t = datos == null ? null : leerTransaccion(datos, AMBIENTE_PRUEBAS);
            if (t == null || !esperado.equals(t.id())) {
                log.warn("Wompi: la respuesta de la consulta no tiene el formato esperado.");
                return ResultadoConsulta.NO_DISPONIBLE;
            }
            return new ResultadoConsulta.Encontrada(t);
        } catch (JacksonException e) {
            log.warn("Wompi: la respuesta de la consulta no es JSON válido.");
            return ResultadoConsulta.NO_DISPONIBLE;
        }
    }

    /** Lee {@code id, reference, amount_in_cents, currency, status} de un objeto; {@code null} si algo no cuadra. */
    private static TransaccionPasarela leerTransaccion(JsonNode nodo, String ambiente) {
        if (nodo == null || !nodo.isObject()) {
            return null;
        }
        String id = texto(nodo.get("id"));
        String referencia = texto(nodo.get("reference"));
        Long monto = entero(nodo.get("amount_in_cents"));
        String moneda = texto(nodo.get("currency"));
        String estado = texto(nodo.get("status"));
        if (id == null || !ID.matcher(id).matches() || referencia == null || referencia.length() > 64
                || monto == null || moneda == null || !MONEDA.matcher(moneda).matches()
                || estado == null || !ESTADO.matcher(estado).matches()) {
            return null;
        }
        return new TransaccionPasarela(id, referencia, monto, moneda, estado, ambiente);
    }

    // ------------------------------------------------------------ eventos

    @Override
    public Optional<EventoVerificado> verificarEvento(byte[] cuerpo) {
        JsonNode raiz;
        try {
            raiz = cuerpo == null ? null : JSON.readTree(cuerpo);
        } catch (JacksonException e) {
            throw new EventoMalFormado("El cuerpo no es un JSON válido.");
        }
        if (raiz == null || !raiz.isObject()) {
            throw new EventoMalFormado("El cuerpo no es un JSON válido.");
        }
        if (!eventos) {
            return Optional.empty();
        }
        // Ambiente: solo pruebas. Se compara el valor, no su presencia.
        if (!AMBIENTE_PRUEBAS.equals(texto(raiz.get("environment")))) {
            return Optional.empty();
        }
        JsonNode firma = raiz.get("signature");
        JsonNode datos = raiz.get("data");
        if (firma == null || !firma.isObject() || datos == null || !datos.isObject()) {
            return Optional.empty();
        }
        String checksum = texto(firma.get("checksum"));
        if (checksum == null || !CHECKSUM.matcher(checksum).matches()) {
            return Optional.empty();
        }
        List<String> propiedades = leerPropiedades(firma.get("properties"));
        String marca = enteroTexto(raiz.get("timestamp"));
        if (propiedades == null || marca == null) {
            return Optional.empty();
        }
        String tipo = texto(raiz.get("event"));
        tipo = tipo == null ? "" : tipo;
        boolean esTransaccion = EventoVerificado.TRANSACCION_ACTUALIZADA.equals(tipo);
        if (esTransaccion && !propiedades.containsAll(OBLIGATORIAS)) {
            return Optional.empty();
        }

        StringBuilder base = new StringBuilder();
        for (String propiedad : propiedades) {
            String valor = valorEscalar(datos, propiedad);
            if (valor == null) {
                return Optional.empty();
            }
            base.append(valor);
        }
        base.append(marca).append(secretoEventos);
        byte[] esperado = sha256Hex(base.toString()).getBytes(StandardCharsets.US_ASCII);
        byte[] recibido = checksum.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(esperado, recibido)) {
            return Optional.empty();
        }

        String checksumNormalizado = checksum.toLowerCase(Locale.ROOT);
        if (!esTransaccion) {
            return Optional.of(new EventoVerificado(checksumNormalizado, tipo, null));
        }
        // Firma válida: lo que falte de la transacción es un evento defectuoso, no una falsificación.
        JsonNode nodoTransaccion = datos.get("transaction");
        TransaccionPasarela transaccion = leerTransaccion(nodoTransaccion, AMBIENTE_PRUEBAS);
        if (transaccion == null) {
            throw new EventoMalFormado("El evento no trae una transacción válida.");
        }
        return Optional.of(new EventoVerificado(checksumNormalizado, tipo, transaccion));
    }

    /** Lista de textos, hasta 20, sin duplicados, cada una una ruta {@code [a-z_.]}; {@code null} si no cumple. */
    private static List<String> leerPropiedades(JsonNode nodo) {
        if (nodo == null || !nodo.isArray() || nodo.size() == 0 || nodo.size() > MAX_PROPIEDADES) {
            return null;
        }
        List<String> lista = new ArrayList<>(nodo.size());
        Set<String> vistas = new HashSet<>();
        for (JsonNode elemento : nodo) {
            String ruta = texto(elemento);
            if (ruta == null || ruta.length() > 64 || !RUTA.matcher(ruta).matches() || !vistas.add(ruta)) {
                return null;
            }
            lista.add(ruta);
        }
        return lista;
    }

    /**
     * Valor escalar de {@code data.<ruta>} como texto tal cual llega: texto, entero (sin notación
     * científica) o booleano. Nulo, objeto, arreglo, decimal o ruta ausente: {@code null} (inválido).
     */
    private static String valorEscalar(JsonNode datos, String ruta) {
        JsonNode actual = datos;
        for (String segmento : ruta.split("\\.")) {
            if (actual == null || !actual.isObject()) {
                return null;
            }
            actual = actual.get(segmento);
        }
        if (actual == null) {
            return null;
        }
        if (actual.isString()) {
            return actual.asString();
        }
        if (actual.isIntegralNumber()) {
            return actual.bigIntegerValue().toString();
        }
        if (actual.isBoolean()) {
            return actual.booleanValue() ? "true" : "false";
        }
        return null;
    }

    // ------------------------------------------------------------ apoyo

    private static String texto(JsonNode nodo) {
        return nodo != null && nodo.isString() ? nodo.asString() : null;
    }

    /** Entero que cabe en un {@code long}; {@code null} si no lo es (incluye decimales). */
    private static Long entero(JsonNode nodo) {
        if (nodo == null || !nodo.isIntegralNumber() || !nodo.canConvertToLong()) {
            return null;
        }
        return nodo.longValue();
    }

    private static String enteroTexto(JsonNode nodo) {
        if (nodo == null || !nodo.isIntegralNumber()) {
            return null;
        }
        return nodo.bigIntegerValue().toString();
    }

    private static String limpio(String valor) {
        return valor == null ? "" : valor.trim();
    }

    /** Acepta https, o http solo hacia el propio equipo (pruebas); sin credenciales, parámetros ni fragmento. */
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

    private static String codificar(String valor) {
        return URLEncoder.encode(valor, StandardCharsets.UTF_8);
    }

    static String sha256Hex(String texto) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 es obligatorio en toda JVM.
            throw new IllegalStateException(e);
        }
    }

    private static Throwable causa(ExecutionException e) {
        return e.getCause() == null ? e : e.getCause();
    }

    /** Respuesta demasiado grande: se aborta la lectura. */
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
