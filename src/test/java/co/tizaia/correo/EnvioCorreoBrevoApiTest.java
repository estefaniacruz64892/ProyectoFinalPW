package co.tizaia.correo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EnvioCorreoBrevoApiTest {

    private HttpServer servidor;
    private final AtomicReference<String> cuerpo = new AtomicReference<>();
    private final AtomicReference<String> llave = new AtomicReference<>();
    private volatile int estado = 201;

    @BeforeEach
    void iniciar() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/v3/smtp/email", intercambio -> {
            llave.set(intercambio.getRequestHeaders().getFirst("api-key"));
            cuerpo.set(new String(intercambio.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            intercambio.sendResponseHeaders(estado, -1);
            intercambio.close();
        });
        servidor.start();
    }

    @AfterEach
    void detener() {
        servidor.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + servidor.getAddress().getPort() + "/v3/smtp/email";
    }

    @Test
    void enviaRemitenteDestinatarioYTextoConLaLlaveEnLaCabecera() {
        new EnvioCorreoBrevoApi(url(), "xkeysib-prueba", "Tiza IA <hola@tiza.test>")
                .enviar("rector@colegio.test", "Confirma tu correo", "Hola, ñandú");

        assertThat(llave.get()).isEqualTo("xkeysib-prueba");
        JsonNode json = JsonMapper.builder().build().readTree(cuerpo.get());
        assertThat(json.get("sender").get("email").asString()).isEqualTo("hola@tiza.test");
        assertThat(json.get("sender").get("name").asString()).isEqualTo("Tiza IA");
        assertThat(json.get("to").get(0).get("email").asString()).isEqualTo("rector@colegio.test");
        assertThat(json.get("subject").asString()).isEqualTo("Confirma tu correo");
        assertThat(json.get("textContent").asString()).isEqualTo("Hola, ñandú");
    }

    @Test
    void remitenteSinNombre() {
        new EnvioCorreoBrevoApi(url(), "k", "hola@tiza.test").enviar("a@b.test", "s", "t");

        JsonNode json = JsonMapper.builder().build().readTree(cuerpo.get());
        assertThat(json.get("sender").get("email").asString()).isEqualTo("hola@tiza.test");
        assertThat(json.get("sender").has("name")).isFalse();
    }

    @Test
    void unaRespuestaDeErrorLanzaExcepcionSinElContenido() {
        estado = 401;
        EnvioCorreoBrevoApi envio = new EnvioCorreoBrevoApi(url(), "k", "hola@tiza.test");

        assertThatThrownBy(() -> envio.enviar("a@b.test", "s", "enlace-secreto"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("401")
                .hasMessageNotContaining("enlace-secreto");
    }

    @Test
    void exigeLlaveYRemitente() {
        assertThatThrownBy(() -> new EnvioCorreoBrevoApi(url(), " ", "hola@tiza.test"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EnvioCorreoBrevoApi(url(), "k", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
