package co.tizaia.correo;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Envío real por la API HTTPS de Brevo ({@code POST /v3/smtp/email}). Existe porque algunos
 * proveedores de hosting (Railway en sus planes Trial y Hobby) bloquean los puertos SMTP salientes;
 * esta vía usa el puerto 443. Texto plano, UTF-8.
 */
public class EnvioCorreoBrevoApi implements EnvioCorreo {

    public static final String URL_PREDETERMINADA = "https://api.brevo.com/v3/smtp/email";

    private static final Logger log = LoggerFactory.getLogger(EnvioCorreoBrevoApi.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration PLAZO = Duration.ofSeconds(15);

    private final HttpClient cliente;
    private final URI url;
    private final String llave;
    private final String remitenteCorreo;
    private final String remitenteNombre;

    /**
     * @param remitente dirección verificada en Brevo, sola ({@code a@b.co}) o con nombre
     *                  ({@code Tiza IA <a@b.co>})
     */
    public EnvioCorreoBrevoApi(String url, String llave, String remitente) {
        if (llave == null || llave.isBlank()) {
            throw new IllegalArgumentException("Falta la llave de la API de Brevo.");
        }
        if (remitente == null || remitente.isBlank()) {
            throw new IllegalArgumentException("La API de Brevo exige un remitente (TIZA_MAIL_FROM).");
        }
        this.url = URI.create(url);
        this.llave = llave.trim();
        String r = remitente.trim();
        int abre = r.indexOf('<');
        int cierra = r.indexOf('>');
        if (abre >= 0 && cierra > abre) {
            this.remitenteCorreo = r.substring(abre + 1, cierra).trim();
            String nombre = r.substring(0, abre).trim();
            this.remitenteNombre = nombre.isEmpty() ? null : nombre;
        } else {
            this.remitenteCorreo = r;
            this.remitenteNombre = null;
        }
        this.cliente = HttpClient.newBuilder()
                .connectTimeout(PLAZO)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public void enviar(String para, String asunto, String texto) {
        ObjectNode cuerpo = JSON.createObjectNode();
        ObjectNode remitente = cuerpo.putObject("sender");
        remitente.put("email", remitenteCorreo);
        if (remitenteNombre != null) {
            remitente.put("name", remitenteNombre);
        }
        cuerpo.putArray("to").addObject().put("email", para);
        cuerpo.put("subject", asunto);
        cuerpo.put("textContent", texto);

        HttpRequest peticion = HttpRequest.newBuilder(url)
                .timeout(PLAZO)
                .header("api-key", llave)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(cuerpo), StandardCharsets.UTF_8))
                .build();
        HttpResponse<Void> respuesta;
        try {
            respuesta = cliente.send(peticion, HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo conectar con la API de Brevo.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Envío interrumpido.", e);
        }
        int estado = respuesta.statusCode();
        if (estado < 200 || estado >= 300) {
            // Solo el código: la respuesta de Brevo podría repetir datos del mensaje.
            log.warn("La API de Brevo rechazó el envío con estado HTTP {}.", estado);
            throw new IllegalStateException("La API de Brevo respondió " + estado + ".");
        }
    }
}
