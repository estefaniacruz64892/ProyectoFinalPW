package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.tizaia.config.PropiedadesTiza;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Wompi sin Spring: checkout, verificación de eventos y consulta contra un Wompi FALSO local. */
class WompiPasarelaTest {

    private static final FalsoWompi FALSO = new FalsoWompi();
    private static final String REF = "TZ-00112233445566778899aabbccddeeff";

    @AfterAll
    static void cerrar() {
        FALSO.close();
    }

    @BeforeEach
    void limpiar() {
        FALSO.limpiar();
    }

    private static PropiedadesTiza.Wompi props(String publica, String privada, String integridad, String eventos,
                                              String api) {
        return new PropiedadesTiza.Wompi(publica, privada, integridad, eventos, api,
                PropiedadesTiza.Wompi.CHECKOUT);
    }

    private static WompiPasarela completa() {
        return new WompiPasarela(props("pub_test_prueba", "prv_test_prueba", "integridad_prueba",
                "eventos_prueba", FALSO.urlApi()), Duration.ofSeconds(5));
    }

    // ------------------------------------------------------------ configuración

    @Test
    void conTodoLoNecesarioEstaConfigurada() {
        WompiPasarela p = completa();
        assertThat(p.configurada()).isTrue();
        assertThat(p.eventosConfigurados()).isTrue();
    }

    @Test
    void sinLlavesNoEstaConfigurada() {
        WompiPasarela p = new WompiPasarela(props(null, null, null, null, PropiedadesTiza.Wompi.API_SANDBOX),
                Duration.ofSeconds(5));
        assertThat(p.configurada()).isFalse();
        assertThat(p.eventosConfigurados()).isFalse();
        assertThatThrownBy(() -> p.urlCheckout(new SolicitudCheckout(REF, 1, "COP", "http://localhost/x")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(p.consultar("abc-123")).isInstanceOf(ResultadoConsulta.NoDisponible.class);
    }

    @Test
    void llavesQueNoSonDePruebaDejanTodoSinConfigurar() {
        for (WompiPasarela p : List.of(
                new WompiPasarela(props("pub_prod_x", "prv_test_x", "i", "e", FALSO.urlApi()), Duration.ofSeconds(1)),
                new WompiPasarela(props("pub_test_x", "prv_prod_x", "i", "e", FALSO.urlApi()), Duration.ofSeconds(1)))) {
            assertThat(p.configurada()).isFalse();
            assertThat(p.eventosConfigurados()).isFalse();
        }
    }

    @Test
    void sinSecretoDeEventosElCobroFuncionaYElWebhookNo() {
        WompiPasarela p = new WompiPasarela(props("pub_test_x", "prv_test_x", "i", "", FALSO.urlApi()),
                Duration.ofSeconds(1));
        assertThat(p.configurada()).isTrue();
        assertThat(p.eventosConfigurados()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://sandbox.wompi.co/v1", "ftp://x/v1", "https://u:p@sandbox.wompi.co/v1",
            "https://sandbox.wompi.co/v1?x=1", "no es url", "https://sandbox.wompi.co/v1#f"})
    void unaDireccionDeApiInsegura_dejaLaPasarelaSinConfigurar(String api) {
        WompiPasarela p = new WompiPasarela(props("pub_test_x", "prv_test_x", "i", "e", api), Duration.ofSeconds(1));
        assertThat(p.configurada()).isFalse();
    }

    @Test
    void laClaveSecretaNoApareceEnToStringDeLasPropiedades() {
        PropiedadesTiza.Wompi w = props("pub_test_visible", "prv_test_secreta", "integridad_secreta",
                "eventos_secretos", FALSO.urlApi());
        assertThat(w.toString()).doesNotContain("prv_test_secreta", "integridad_secreta", "eventos_secretos",
                "pub_test_visible");
    }

    // ------------------------------------------------------------ checkout

    @Test
    void firmaDeIntegridadCoincideConElVectorCalculadoAparte() {
        // sha256("TZ-00112233445566778899aabbccddeeff" + "2000000" + "COP" + "integridad_prueba"), con python.
        String vector = "6586b914c6a303fa51f84677ff499137825efdabfd8e76ec70ee9749ec1a5326";
        String url = completa().urlCheckout(new SolicitudCheckout(REF, 2_000_000L, "COP",
                "http://localhost:8080/pagos/resultado"));

        assertThat(url).isEqualTo("https://checkout.wompi.co/p/?public-key=pub_test_prueba&currency=COP"
                + "&amount-in-cents=2000000&reference=" + REF + "&signature:integrity=" + vector
                + "&redirect-url=http%3A%2F%2Flocalhost%3A8080%2Fpagos%2Fresultado");
        assertThat(url).doesNotContain("@", "email", "prv_test", "integridad_prueba", "eventos_prueba");
    }

    @Test
    void losParametrosSeCodifican() {
        String url = completa().urlCheckout(new SolicitudCheckout(REF, 1, "COP",
                "http://localhost:8080/a b?x=1&y=2#z"));
        assertThat(url).contains("&redirect-url=http%3A%2F%2Flocalhost%3A8080%2Fa+b%3Fx%3D1%26y%3D2%23z");
        assertThat(url.indexOf('#')).isEqualTo(-1);
        assertThat(url.split("&")).hasSize(6);
    }

    // ------------------------------------------------------------ eventos

    private static byte[] bytes(String json) {
        return json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static EventoPrueba evento() {
        return new EventoPrueba(REF, 2_000_000L).transaccion("tx-123-456");
    }

    @Test
    void eventoValidoDaLaTransaccionYElChecksumEnMinusculas() {
        EventoPrueba e = evento();
        Optional<EventoVerificado> r = completa().verificarEvento(bytes(e.json()));

        assertThat(r).isPresent();
        assertThat(r.get().tipo()).isEqualTo("transaction.updated");
        assertThat(r.get().transaccion()).isEqualTo(
                new TransaccionPasarela("tx-123-456", REF, 2_000_000L, "COP", "APPROVED", "test"));
        assertThat(r.get().checksum()).isEqualTo("ac106638d95b20934cbda200e451365e17a088cf032aeb86553dddda0a67ea38");
    }

    @Test
    void elCuerpoQueGeneraElScriptDePruebaEsVerificable() {
        // Salida real de scripts/enviar-evento-prueba.ps1 con el secreto eventos_prueba (ConvertTo-Json -Compress).
        String cuerpo = "{\"event\":\"transaction.updated\",\"data\":{\"transaction\":{\"id\":\"tx-demo-1\","
                + "\"amount_in_cents\":2000000,\"reference\":\"TZ-00112233445566778899aabbccddeeff\","
                + "\"currency\":\"COP\",\"status\":\"APPROVED\"}},\"environment\":\"test\",\"signature\":"
                + "{\"properties\":[\"transaction.id\",\"transaction.status\",\"transaction.amount_in_cents\"],"
                + "\"checksum\":\"9fbec38deee6e4215fcea2562cd3b19df6947a6bb46a32d7625899f783e2fc93\"},"
                + "\"timestamp\":1796101828}";
        Optional<EventoVerificado> r = completa().verificarEvento(bytes(cuerpo));
        assertThat(r).isPresent();
        assertThat(r.get().transaccion()).isEqualTo(
                new TransaccionPasarela("tx-demo-1", REF, 2_000_000L, "COP", "APPROVED", "test"));
    }

    @Test
    void elChecksumSeAceptaEnMayusculas() {
        String json = evento().json(raiz -> EventoPrueba.firmaDe(raiz).computeIfPresent("checksum",
                (k, v) -> v.toString().toUpperCase()));
        Optional<EventoVerificado> r = completa().verificarEvento(bytes(json));
        assertThat(r).isPresent();
        assertThat(r.get().checksum()).isEqualTo(r.get().checksum().toLowerCase());
    }

    private void assertRechazado(Consumer<Map<String, Object>> alteracion) {
        assertThat(completa().verificarEvento(bytes(evento().json(alteracion)))).isEmpty();
    }

    @Test
    void alterarCadaPropiedadFirmadaInvalidaElEvento() {
        assertRechazado(raiz -> EventoPrueba.transaccionDe(raiz).put("id", "tx-999-999"));
        assertRechazado(raiz -> EventoPrueba.transaccionDe(raiz).put("status", "DECLINED"));
        assertRechazado(raiz -> EventoPrueba.transaccionDe(raiz).put("amount_in_cents", 1_000_000L));
    }

    @Test
    void alterarTimestampOChecksumInvalidaElEvento() {
        assertRechazado(raiz -> raiz.put("timestamp", 1_700_000_001L));
        assertRechazado(raiz -> EventoPrueba.firmaDe(raiz).put("checksum", "0".repeat(64)));
        assertRechazado(raiz -> EventoPrueba.firmaDe(raiz).put("checksum", "abc"));
        assertRechazado(raiz -> EventoPrueba.firmaDe(raiz).remove("checksum"));
        assertRechazado(raiz -> raiz.remove("signature"));
        assertRechazado(raiz -> raiz.put("timestamp", "1700000000"));
    }

    @Test
    void cambiarElOrdenDeLasPropiedadesInvalidaLaFirma() {
        assertRechazado(raiz -> EventoPrueba.firmaDe(raiz).put("properties",
                List.of("transaction.status", "transaction.id", "transaction.amount_in_cents")));
    }

    @Test
    void ambienteDistintoDeTestSeRechazaAunqueLaFirmaSeaValida() {
        EventoPrueba e = evento();
        e.ambiente = "prod";
        assertThat(completa().verificarEvento(bytes(e.json()))).isEmpty();
        assertRechazado(raiz -> raiz.remove("environment"));
    }

    @Test
    void faltandoUnaPropiedadObligatoriaSeRechazaAunqueLaFirmaSeaValida() {
        for (String falta : List.of("transaction.id", "transaction.status", "transaction.amount_in_cents")) {
            EventoPrueba e = evento();
            e.propiedades.remove(falta);
            assertThat(completa().verificarEvento(bytes(e.json()))).as(falta).isEmpty();
        }
        EventoPrueba solo = evento();
        solo.propiedades = new ArrayList<>(List.of("transaction.reference"));
        assertThat(completa().verificarEvento(bytes(solo.json()))).isEmpty();
    }

    /** Evento firmado con {@code extras} campos más, todos presentes y firmados. */
    private static String jsonConExtras(int extras) {
        EventoPrueba e = evento();
        for (int i = 0; i < extras; i++) {
            e.propiedades.add("transaction.campo_" + (char) ('a' + i));
        }
        return e.json(raiz -> {
            for (int i = 0; i < extras; i++) {
                EventoPrueba.transaccionDe(raiz).put("campo_" + (char) ('a' + i), "v" + i);
            }
            EventoPrueba.firmaDe(raiz).put("checksum", EventoPrueba.checksum(EventoPrueba.mapa(raiz.get("data")),
                    e.propiedades, e.timestamp, e.secreto));
        });
    }

    @Test
    void exactamenteVeintePropiedadesSePermitenYVeintiunaNo() {
        assertThat(completa().verificarEvento(bytes(jsonConExtras(17)))).isPresent();
        assertThat(completa().verificarEvento(bytes(jsonConExtras(18)))).isEmpty();
    }

    @Test
    void propiedadesDuplicadasOVaciasSeRechazan() {
        EventoPrueba duplicadas = evento();
        duplicadas.propiedades.add("transaction.id");
        assertThat(completa().verificarEvento(bytes(duplicadas.json()))).isEmpty();
        assertRechazado(raiz -> EventoPrueba.firmaDe(raiz).put("properties", List.of()));
        assertRechazado(raiz -> EventoPrueba.firmaDe(raiz).put("properties", "transaction.id"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Transaction.id", "transaction..id", ".transaction.id", "transaction.id.",
            "transaction.id1", "transaction id", "transaction/id", "transaction.id\n"})
    void rutasConCaracteresOFormaInvalidosSeRechazan(String ruta) {
        EventoPrueba e = evento();
        String json = e.json(raiz -> EventoPrueba.firmaDe(raiz).put("properties",
                List.of("transaction.id", "transaction.status", "transaction.amount_in_cents", ruta)));
        assertThat(completa().verificarEvento(bytes(json))).isEmpty();
    }

    @Test
    void valoresNulosObjetosYDecimalesSonInvalidosPeroLosEnterosSeConcatenanTalCual() {
        // Se firma con el valor extra y se verifica: null, objeto y decimal NO pueden entrar en la firma.
        for (Object invalido : new Object[] {null, Map.of("a", 1), List.of(1), 1.5}) {
            EventoPrueba e = evento();
            e.propiedades.add("transaction.extra");
            String json = e.json(raiz -> {
                EventoPrueba.transaccionDe(raiz).put("extra", invalido);
                EventoPrueba.firmaDe(raiz).put("checksum", EventoPrueba.checksum(EventoPrueba.mapa(raiz.get("data")),
                        e.propiedades, e.timestamp, e.secreto));
            });
            assertThat(completa().verificarEvento(bytes(json))).as(String.valueOf(invalido)).isEmpty();
        }
        // Entero grande (sin notación científica) y booleano: válidos.
        EventoPrueba e = evento();
        e.propiedades.add("transaction.extra");
        e.propiedades.add("transaction.otro");
        String json = e.json(raiz -> {
            EventoPrueba.transaccionDe(raiz).put("extra", 12345678901234567L);
            EventoPrueba.transaccionDe(raiz).put("otro", true);
            EventoPrueba.firmaDe(raiz).put("checksum", EventoPrueba.checksum(EventoPrueba.mapa(raiz.get("data")),
                    e.propiedades, e.timestamp, e.secreto));
        });
        assertThat(completa().verificarEvento(bytes(json))).isPresent();
    }

    @Test
    void eventoDeOtroTipoConFirmaValidaNoTrae_transaccion() {
        EventoPrueba e = evento();
        e.tipo = "nequi_token.updated";
        Optional<EventoVerificado> r = completa().verificarEvento(bytes(e.json()));
        assertThat(r).isPresent();
        assertThat(r.get().tipo()).isEqualTo("nequi_token.updated");
        assertThat(r.get().transaccion()).isNull();
    }

    @Test
    void cuerpoQueNoEsJsonObjetoEsMalFormado() {
        WompiPasarela p = completa();
        for (String cuerpo : new String[] {"", "no es json", "[1,2]", "\"texto\"", "{\"a\":", "null", "{\"a\":1,\"a\":2}"}) {
            assertThatThrownBy(() -> p.verificarEvento(bytes(cuerpo))).as(cuerpo).isInstanceOf(EventoMalFormado.class);
        }
        assertThatThrownBy(() -> p.verificarEvento(null)).isInstanceOf(EventoMalFormado.class);
    }

    @Test
    void conFirmaValidaPeroSinTransaccionCompletaEsMalFormado() {
        EventoPrueba e = evento();
        String json = e.json(raiz -> {
            EventoPrueba.transaccionDe(raiz).remove("reference");
        });
        assertThatThrownBy(() -> completa().verificarEvento(bytes(json))).isInstanceOf(EventoMalFormado.class);
    }

    @Test
    void sinSecretoDeEventosNuncaVerifica() {
        WompiPasarela p = new WompiPasarela(props("pub_test_x", "prv_test_x", "i", "", FALSO.urlApi()),
                Duration.ofSeconds(1));
        assertThat(p.verificarEvento(bytes(evento().json()))).isEmpty();
    }

    // ------------------------------------------------------------ consulta

    @Test
    void consultaEncontradaConLaLlavePrivadaEnLaCabecera() {
        FALSO.transaccion("tx-1-1", REF, 2_000_000L, "COP", "APPROVED");

        ResultadoConsulta r = completa().consultar("tx-1-1");

        assertThat(r).isEqualTo(new ResultadoConsulta.Encontrada(
                new TransaccionPasarela("tx-1-1", REF, 2_000_000L, "COP", "APPROVED", "test")));
        assertThat(FALSO.autorizaciones()).containsExactly("Bearer prv_test_prueba");
        assertThat(FALSO.rutas()).containsExactly("/v1/transactions/tx-1-1");
    }

    @Test
    void noEncontradaCuandoWompiDa404() {
        assertThat(completa().consultar("tx-no-existe")).isInstanceOf(ResultadoConsulta.NoEncontrada.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 401, 403, 429, 400})
    void otrosEstadosHttpSonNoDisponible(int estado) {
        FALSO.responder("tx-e", estado, "{\"error\":{}}");
        assertThat(completa().consultar("tx-e")).isInstanceOf(ResultadoConsulta.NoDisponible.class);
    }

    @Test
    void laRedireccionNoSeSigue() {
        FALSO.transaccion("tx-destino", REF, 2_000_000L, "COP", "APPROVED");
        FALSO.redirigir("tx-r", FALSO.urlApi() + "/transactions/tx-destino");

        assertThat(completa().consultar("tx-r")).isInstanceOf(ResultadoConsulta.NoDisponible.class);
        assertThat(FALSO.rutas()).containsExactly("/v1/transactions/tx-r");
    }

    @Test
    void jsonRotoOIncompletoEsNoDisponible() {
        FALSO.responder("tx-j", 200, "{\"data\":{\"id\":");
        FALSO.responder("tx-k", 200, "{\"data\":{\"id\":\"tx-k\"}}");
        FALSO.responder("tx-l", 200, "[]");
        FALSO.responder("tx-m", 200, "{\"data\":{\"id\":\"tx-m\",\"reference\":\"r\",\"amount_in_cents\":1.5,"
                + "\"currency\":\"COP\",\"status\":\"APPROVED\"}}");
        FALSO.transaccion("otro-id", REF, 1, "COP", "APPROVED");
        FALSO.responder("tx-n", 200, "{\"data\":{\"id\":\"otro-id\",\"reference\":\"r\",\"amount_in_cents\":1,"
                + "\"currency\":\"COP\",\"status\":\"APPROVED\"}}");
        WompiPasarela p = completa();
        for (String id : List.of("tx-j", "tx-k", "tx-l", "tx-m", "tx-n")) {
            assertThat(p.consultar(id)).as(id).isInstanceOf(ResultadoConsulta.NoDisponible.class);
        }
    }

    @Test
    void respuestaMayorDe64KbEsNoDisponible() {
        FALSO.gigante("tx-g", 200_000);
        FALSO.gigante("tx-h", 70_000);
        WompiPasarela p = completa();
        assertThat(p.consultar("tx-g")).isInstanceOf(ResultadoConsulta.NoDisponible.class);
        assertThat(p.consultar("tx-h")).isInstanceOf(ResultadoConsulta.NoDisponible.class);
    }

    @Test
    void respuestaLentaSuperaElPlazoTotal() {
        FALSO.conRetardo("tx-lenta", 3_000, "{\"data\":{}}");
        WompiPasarela p = new WompiPasarela(props("pub_test_x", "prv_test_x", "i", "e", FALSO.urlApi()),
                Duration.ofMillis(400));
        long inicio = System.nanoTime();

        assertThat(p.consultar("tx-lenta")).isInstanceOf(ResultadoConsulta.NoDisponible.class);

        assertThat(Duration.ofNanos(System.nanoTime() - inicio)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void servidorCaidoEsNoDisponible() {
        FalsoWompi caido = new FalsoWompi();
        String api = caido.urlApi();
        caido.close();
        WompiPasarela p = new WompiPasarela(props("pub_test_x", "prv_test_x", "i", "e", api), Duration.ofSeconds(2));
        assertThat(p.consultar("tx-1")).isInstanceOf(ResultadoConsulta.NoDisponible.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../etc/passwd", "a/b", "a?x=1", "a b", "", "%2e%2e", "a#b", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void idsMaliciososNoLlegannuncaALaRed(String id) {
        assertThat(completa().consultar(id)).isInstanceOf(ResultadoConsulta.NoEncontrada.class);
        assertThat(completa().consultar(null)).isInstanceOf(ResultadoConsulta.NoEncontrada.class);
        assertThat(FALSO.peticiones()).isZero();
    }
}
