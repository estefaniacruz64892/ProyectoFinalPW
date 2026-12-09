package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * El webhook contra Tomcat de verdad (puerto aleatorio, solo loopback): aquí sí hay transferencia
 * {@code chunked}, que MockMvc no puede simular, y no hay sesión ni token CSRF.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WebhookHttpRealTest extends PruebaPagos {

    @LocalServerPort
    private int puerto;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    private HttpResponse<String> enviar(HttpRequest.BodyPublisher cuerpo) throws Exception {
        HttpRequest peticion = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + "/api/pagos/webhook"))
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(10)).POST(cuerpo).build();
        return cliente.send(peticion, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** Sin longitud conocida: el cliente usa Transfer-Encoding: chunked. */
    private static HttpRequest.BodyPublisher enChunks(byte[] bytes) {
        return BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes));
    }

    private static byte[] relleno(int tamano) {
        byte[] bytes = new byte[tamano];
        Arrays.fill(bytes, (byte) 'x');
        return bytes;
    }

    @Test
    void chunkedMayorDe64KbDa413() throws Exception {
        HttpResponse<String> r = enviar(enChunks(relleno(70_000)));
        assertThat(r.statusCode()).isEqualTo(413);
        assertThat(r.body()).contains("\"error\"");
    }

    @Test
    void contentLengthMayorDe64KbDa413() throws Exception {
        HttpResponse<String> r = enviar(BodyPublishers.ofByteArray(relleno(70_000)));
        assertThat(r.statusCode()).isEqualTo(413);
    }

    @Test
    void chunkedDeExactamente64KbPasaElTopeYFallaPorLaFirma() throws Exception {
        String exacto = "{\"a\":\"" + "x".repeat(65_536 - 8) + "\"}";
        HttpResponse<String> r = enviar(enChunks(exacto.getBytes(StandardCharsets.UTF_8)));
        assertThat(r.statusCode()).isEqualTo(401);
    }

    @Test
    void chunkedValidoSinCsrfNiSesionAprueba() throws Exception {
        long u = usuarioDirecto();
        String ref = crearPagoBasico(u);
        String id = "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        String json = new EventoPrueba(ref, MONTO_BASICO).transaccion(id).json();

        HttpResponse<String> r = enviar(enChunks(json.getBytes(StandardCharsets.UTF_8)));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).isEqualTo("{\"ok\":true}");
        assertThat(estadoPago(ref)).isEqualTo("aprobado");
        assertThat(suscripcionesActivas(u)).isEqualTo(1);
        // Cabeceras de seguridad de la respuesta.
        assertThat(r.headers().firstValue("Cache-Control")).contains("no-store");
    }

    @Test
    void despuesDeUn413ElServidorSigueAtendiendo() throws Exception {
        enviar(enChunks(relleno(200_000)));
        assertThat(enviar(enChunks("{}".getBytes(StandardCharsets.UTF_8))).statusCode()).isEqualTo(401);
    }
}
