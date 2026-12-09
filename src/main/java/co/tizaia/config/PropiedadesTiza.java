package co.tizaia.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Propiedades {@code tiza.*}. Los secretos no aparecen en {@code toString}.
 *
 * @param admin   credenciales del administrador inicial
 * @param wompi   llaves de la pasarela Wompi
 * @param baseUrl  URL publica de la aplicacion (retorno de la pasarela)
 * @param contacto correo de contacto del pie y la politica de privacidad (opcional)
 * @param correo   ajustes del correo saliente
 * @param respaldo llave del servidor para el sobre de respaldo de la DEK
 * @param gemini   motor de respuestas Gemini (opcional: sin llave se usa el motor simulado)
 */
@ConfigurationProperties("tiza")
public record PropiedadesTiza(
        @DefaultValue Admin admin,
        @DefaultValue Wompi wompi,
        @DefaultValue("http://localhost:8080") String baseUrl,
        String contacto,
        @DefaultValue Correo correo,
        @DefaultValue Respaldo respaldo,
        @DefaultValue Gemini gemini) {

    /**
     * API de Gemini (Google AI Studio). La llave solo viaja en la cabecera {@code x-goog-api-key} y
     * jamás aparece en {@code toString}.
     *
     * @param modelo valor configurable; verifique el nombre vigente en AI Studio
     * @param apiUrl base de la API, sin barra final (https salvo localhost)
     */
    public record Gemini(String apiKey,
                         @DefaultValue("gemini-4-hydrogen") String modelo,
                         @DefaultValue("https://generativelanguage.googleapis.com/v1beta") String apiUrl,
                         @DefaultValue("30") int plazoSegundos,
                         @DefaultValue("2048") int maxTokensSalida,
                         @DefaultValue("0.3") double temperatura) {

        public boolean configurado() {
            return hayTexto(apiKey);
        }

        @Override
        public String toString() {
            return "Gemini[configurado=" + configurado() + ", modelo=" + modelo + ", llave=***]";
        }
    }

    /**
     * Correo saliente: {@code remitente} es opcional (si falta se usa el usuario SMTP);
     * {@code asincrono} envía en un hilo aparte para que la respuesta no dependa del servidor SMTP.
     */
    public record Correo(String remitente, @DefaultValue("true") boolean asincrono) {
    }

    /** Llave de respaldo del servidor (Base64 de 32 bytes). Jamás aparece en {@code toString}. */
    public record Respaldo(String llave) {

        public boolean configurada() {
            return hayTexto(llave);
        }

        @Override
        public String toString() {
            return "Respaldo[configurada=" + configurada() + ", llave=***]";
        }
    }

    /** Administrador inicial; se crea solo si no existe ningun admin. */
    public record Admin(String email, String password) {

        public boolean configurado() {
            return hayTexto(email) && hayTexto(password);
        }

        @Override
        public String toString() {
            return "Admin[configurado=" + configurado() + ", credenciales=***]";
        }
    }

    /**
     * Llaves y direcciones de Wompi.
     *
     * @param apiUrl      base de la API (sandbox por defecto); sin barra final
     * @param checkoutUrl dirección del checkout alojado; se le agregan los parámetros
     */
    public record Wompi(String publicKey, String privateKey, String integritySecret, String eventsSecret,
                        String apiUrl, String checkoutUrl) {

        public static final String API_SANDBOX = "https://sandbox.wompi.co/v1";
        public static final String CHECKOUT = "https://checkout.wompi.co/p/";

        @ConstructorBinding
        public Wompi(String publicKey, String privateKey, String integritySecret, String eventsSecret,
                     @DefaultValue(API_SANDBOX) String apiUrl, @DefaultValue(CHECKOUT) String checkoutUrl) {
            this.publicKey = publicKey;
            this.privateKey = privateKey;
            this.integritySecret = integritySecret;
            this.eventsSecret = eventsSecret;
            this.apiUrl = apiUrl;
            this.checkoutUrl = checkoutUrl;
        }

        /** Sin direcciones propias: usa las de Wompi. */
        public Wompi(String publicKey, String privateKey, String integritySecret, String eventsSecret) {
            this(publicKey, privateKey, integritySecret, eventsSecret, API_SANDBOX, CHECKOUT);
        }

        /** Verdadero si estan las cuatro llaves necesarias para operar. */
        public boolean configurado() {
            return hayTexto(publicKey) && hayTexto(privateKey)
                    && hayTexto(integritySecret) && hayTexto(eventsSecret);
        }

        @Override
        public String toString() {
            return "Wompi[configurado=" + configurado() + ", llaves=***]";
        }
    }

    private static boolean hayTexto(String valor) {
        return valor != null && !valor.isBlank();
    }
}
