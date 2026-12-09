package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** {@code POST /api/pagos/webhook}: firma, ambiente, duplicados, montos y la máquina de estados del pago. */
class WebhookApiTest extends PruebaPagos {

    private static String tx() {
        return "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private record Listo(long usuario, String referencia) {
    }

    private Listo listo() {
        long u = usuarioDirecto();
        return new Listo(u, crearPagoBasico(u));
    }

    private EventoPrueba evento(Listo l) {
        return new EventoPrueba(l.referencia(), MONTO_BASICO).transaccion(tx());
    }

    private void assertOk(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.texto(r)).isEqualTo("{\"ok\":true}");
    }

    private void assertSinEfecto(Listo l) {
        assertThat(estadoPago(l.referencia())).isEqualTo("pendiente");
        assertThat(transaccionPago(l.referencia())).isNull();
        assertThat(suscripciones(l.usuario())).isZero();
    }

    // ------------------------------------------------------------ camino feliz y duplicados

    @Test
    void eventoValidoApruebaElPagoYActivaElPlan() throws Exception {
        Listo l = listo();
        EventoPrueba e = evento(l);

        assertOk(webhook(e.json()));

        assertThat(estadoPago(l.referencia())).isEqualTo("aprobado");
        assertThat(transaccionPago(l.referencia())).isEqualTo(e.transaccion);
        assertThat(suscripcionesActivas(l.usuario())).isEqualTo(1);
        assertThat(contarEventos("pago.aprobado", l.usuario())).isEqualTo(1);
        assertThat(contarEventos("suscripcion.activada", l.usuario())).isEqualTo(1);
        Map<String, Object> fila = jdbc.queryForMap("SELECT e.* FROM evento_pago e JOIN pago p ON p.id = e.pago_id "
                + "WHERE p.referencia = ?", l.referencia());
        assertThat(fila).containsEntry("origen", "webhook").containsEntry("transaccion", e.transaccion)
                .containsEntry("estado_pasarela", "APPROVED");
        assertThat((String) fila.get("checksum")).matches("[0-9a-f]{64}");
    }

    @Test
    void elWebhookNoNecesitaSesionNiCsrf() throws Exception {
        Listo l = listo();
        // MockMvc sin sesión ni token: es el comportamiento normal del webhook.
        assertOk(webhook(evento(l).json()));
        assertThat(estadoPago(l.referencia())).isEqualTo("aprobado");
    }

    @Test
    void elMismoEventoDosVecesNoActivaDosVeces() throws Exception {
        Listo l = listo();
        String cuerpo = evento(l).json();

        assertOk(webhook(cuerpo));
        java.time.Instant vence = venceEn(l.usuario());
        assertOk(webhook(cuerpo));
        assertOk(webhook(cuerpo));

        assertThat(venceEn(l.usuario())).isEqualTo(vence);
        assertThat(suscripciones(l.usuario())).isEqualTo(1);
        assertThat(eventosPago(l.referencia())).isEqualTo(1);
        assertThat(contarEventos("pago.aprobado", l.usuario())).isEqualTo(1);
        assertThat(contarEventos("suscripcion.activada", l.usuario())).isEqualTo(1);
    }

    @Test
    void elChecksumEnMayusculasTambienEsElMismoEvento() throws Exception {
        Listo l = listo();
        EventoPrueba e = evento(l);
        assertOk(webhook(e.json()));
        String mayusculas = e.json(raiz -> EventoPrueba.firmaDe(raiz).computeIfPresent("checksum",
                (k, v) -> v.toString().toUpperCase()));
        assertOk(webhook(mayusculas));
        assertThat(eventosPago(l.referencia())).isEqualTo(1);
        assertThat(suscripciones(l.usuario())).isEqualTo(1);
    }

    @Test
    void ochoEventosIgualesSimultaneosActivanUnaSolaVez() throws Exception {
        Listo l = listo();
        String cuerpo = evento(l).json();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> futuros = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futuros.add(pool.submit((Callable<Integer>) () -> webhook(cuerpo).getResponse().getStatus()));
            }
            for (Future<Integer> f : futuros) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(suscripciones(l.usuario())).isEqualTo(1);
        assertThat(eventosPago(l.referencia())).isEqualTo(1);
        assertThat(contarEventos("pago.aprobado", l.usuario())).isEqualTo(1);
    }

    // ------------------------------------------------------------ firma, ambiente, formato

    private void assertRechazado(Listo l, Consumer<Map<String, Object>> alteracion) throws Exception {
        String ip = ClientePrueba.ipNueva();
        MvcResult r = webhook(evento(l).json(alteracion), ip);
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(contarEventosPorIp("webhook.rechazado", ip)).isEqualTo(1);
        assertSinEfecto(l);
    }

    @Test
    void cadaPropiedadFirmadaAlteradaDa401SinEfecto() throws Exception {
        Listo l = listo();
        assertRechazado(l, raiz -> EventoPrueba.transaccionDe(raiz).put("id", tx()));
        assertRechazado(l, raiz -> EventoPrueba.transaccionDe(raiz).put("status", "DECLINED"));
        assertRechazado(l, raiz -> EventoPrueba.transaccionDe(raiz).put("amount_in_cents", 1L));
    }

    @Test
    void timestampChecksumYOrdenAlteradosDan401() throws Exception {
        Listo l = listo();
        assertRechazado(l, raiz -> raiz.put("timestamp", 1_700_000_001L));
        assertRechazado(l, raiz -> EventoPrueba.firmaDe(raiz).put("checksum", "0".repeat(64)));
        assertRechazado(l, raiz -> EventoPrueba.firmaDe(raiz).remove("checksum"));
        assertRechazado(l, raiz -> EventoPrueba.firmaDe(raiz).put("properties",
                List.of("transaction.status", "transaction.id", "transaction.amount_in_cents")));
    }

    @Test
    void ambienteDeProduccionDa401AunqueLaFirmaSeaValida() throws Exception {
        Listo l = listo();
        EventoPrueba e = evento(l);
        e.ambiente = "prod";
        String ip = ClientePrueba.ipNueva();
        assertThat(webhook(e.json(), ip).getResponse().getStatus()).isEqualTo(401);
        assertThat(contarEventosPorIp("webhook.rechazado", ip)).isEqualTo(1);
        assertSinEfecto(l);
    }

    @Test
    void propiedadesFaltantesODuplicadasDan401AunqueLaFirmaSeaValida() throws Exception {
        Listo l = listo();
        for (String falta : List.of("transaction.id", "transaction.status", "transaction.amount_in_cents")) {
            EventoPrueba e = evento(l);
            e.propiedades.remove(falta);
            assertThat(webhook(e.json()).getResponse().getStatus()).as(falta).isEqualTo(401);
        }
        EventoPrueba duplicadas = evento(l);
        duplicadas.propiedades.add("transaction.id");
        assertThat(webhook(duplicadas.json()).getResponse().getStatus()).isEqualTo(401);
        assertSinEfecto(l);
    }

    @Test
    void firmaConOtroSecretoDa401() throws Exception {
        Listo l = listo();
        EventoPrueba e = evento(l);
        e.secreto = "otro_secreto";
        assertThat(webhook(e.json()).getResponse().getStatus()).isEqualTo(401);
        assertSinEfecto(l);
    }

    @Test
    void laAuditoriaDeRechazosEsUnoPorIpPorMinuto() throws Exception {
        Listo l = listo();
        String ip = ClientePrueba.ipNueva();
        String alterado = evento(l).json(raiz -> raiz.put("timestamp", 1L));
        for (int i = 0; i < 5; i++) {
            assertThat(webhook(alterado, ip).getResponse().getStatus()).isEqualTo(401);
        }
        assertThat(contarEventosPorIp("webhook.rechazado", ip)).isEqualTo(1);
        // Otra IP audita la suya.
        String otraIp = ClientePrueba.ipNueva();
        webhook(alterado, otraIp);
        assertThat(contarEventosPorIp("webhook.rechazado", otraIp)).isEqualTo(1);

        reloj.avanzar(Duration.ofSeconds(61));
        webhook(alterado, ip);
        assertThat(contarEventosPorIp("webhook.rechazado", ip)).isEqualTo(2);
    }

    @Test
    void elDetalleDelRechazoNoTraeElContenido() throws Exception {
        Listo l = listo();
        String ip = ClientePrueba.ipNueva();
        webhook(evento(l).json(raiz -> raiz.put("timestamp", 5L)), ip);
        String detalle = jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'webhook.rechazado' "
                + "AND ip = ?", String.class, ip);
        assertThat(detalle).doesNotContain(l.referencia(), "eventos_prueba", "checksum");
    }

    @Test
    void jsonInvalidoOQueNoEsObjetoDa400() throws Exception {
        for (String cuerpo : new String[] {"", "no es json", "[]", "{\"a\":", "\"x\"", "{\"a\":1,\"a\":2}"}) {
            MvcResult r = webhook(cuerpo);
            assertThat(r.getResponse().getStatus()).as(cuerpo).isEqualTo(400);
            assertThat(ClientePrueba.json(r).get("error").asString()).isNotBlank();
        }
    }

    @Test
    void elTopeDe64KbSeRespetaAlByte() throws Exception {
        String ip = ClientePrueba.ipNueva();
        // Exactamente 65.536 bytes: pasa el tope y falla por la firma.
        String exacto = "{\"a\":\"" + "x".repeat(65_536 - 8) + "\"}";
        assertThat(exacto.getBytes(StandardCharsets.UTF_8)).hasSize(65_536);
        assertThat(webhook(exacto, ip).getResponse().getStatus()).isEqualTo(401);
        // Un byte más: 413 sin llegar a verificar nada.
        String excede = "{\"a\":\"" + "x".repeat(65_536 - 7) + "\"}";
        MvcResult r = webhook(excede, ip);
        assertThat(r.getResponse().getStatus()).isEqualTo(413);
        assertThat(ClientePrueba.json(r).get("error").asString()).isNotBlank();
    }

    @Test
    void unEventoDeOtroTipoConFirmaValidaDa200SinEfecto() throws Exception {
        Listo l = listo();
        EventoPrueba e = evento(l);
        e.tipo = "nequi_token.updated";
        assertOk(webhook(e.json()));
        assertSinEfecto(l);
    }

    @Test
    void unEstadoDesconocidoDa200SinEfecto() throws Exception {
        Listo l = listo();
        assertOk(webhook(evento(l).estado("EXTRANO").json()));
        assertSinEfecto(l);
    }

    @Test
    void referenciaInexistenteDa200PeroSeAudita() throws Exception {
        String ip = ClientePrueba.ipNueva();
        EventoPrueba e = new EventoPrueba("TZ-" + "a".repeat(32), MONTO_BASICO).transaccion(tx());
        assertOk(webhook(e.json(), ip));
        assertThat(contarEventosPorIp("pago.inconsistente", ip)).isEqualTo(1);
        // El mismo evento otra vez: duplicado, no se vuelve a auditar.
        assertOk(webhook(e.json(), ip));
        assertThat(contarEventosPorIp("pago.inconsistente", ip)).isEqualTo(1);
    }

    @Test
    void referenciaConFormatoInvalidoDa200SinEfecto() throws Exception {
        String ip = ClientePrueba.ipNueva();
        EventoPrueba e = new EventoPrueba("../../etc/passwd", MONTO_BASICO).transaccion(tx());
        assertOk(webhook(e.json(), ip));
        assertThat(contarEventosPorIp("pago.inconsistente", ip)).isEqualTo(1);
    }

    @Test
    void transaccionSinFormatoValidoDa400() throws Exception {
        Listo l = listo();
        MvcResult r = webhook(evento(l).transaccion("tx/../x").json());
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertSinEfecto(l);
    }

    // ------------------------------------------------------------ montos y referencia cambiada

    @Test
    void montoCambiadoNoActivaYSeAudita() throws Exception {
        Listo l = listo();
        EventoPrueba e = new EventoPrueba(l.referencia(), 100_000L).transaccion(tx());
        assertOk(webhook(e.json()));
        assertSinEfecto(l);
        assertThat(contarEventos("pago.inconsistente", l.usuario())).isEqualTo(1);
        assertThat(contarEventos("pago.aprobado", l.usuario())).isZero();
    }

    @Test
    void monedaDistintaNoActivaYSeAudita() throws Exception {
        Listo l = listo();
        EventoPrueba e = evento(l);
        e.moneda = "USD";
        assertOk(webhook(e.json()));
        assertSinEfecto(l);
        assertThat(contarEventos("pago.inconsistente", l.usuario())).isEqualTo(1);
    }

    @Test
    void elMismoEventoConOtraReferenciaSeNeutralizaPorChecksumDuplicado() throws Exception {
        Listo p1 = listo();
        Listo p2 = listo();
        EventoPrueba legitimo = evento(p1);
        assertOk(webhook(legitimo.json()));

        // La referencia no va firmada: se cambia y se reenvía con el mismo checksum.
        String alterado = legitimo.json(raiz -> EventoPrueba.transaccionDe(raiz).put("reference", p2.referencia()));
        assertOk(webhook(alterado));

        assertSinEfecto(p2);
        assertThat(estadoPago(p1.referencia())).isEqualTo("aprobado");
    }

    @Test
    void elMismoEventoConOtraReferenciaSeNeutralizaPorTransaccionUnicaSiLaTransaccionYaSeUso() throws Exception {
        Listo p1 = listo();
        Listo p2 = listo();
        EventoPrueba legitimo = evento(p1);
        // La transacción se confirmó antes por el retorno: su checksum aún no existe en evento_pago.
        confirmacion.confirmar(EventoPago.RETORNO, new TransaccionPasarela(legitimo.transaccion, p1.referencia(),
                MONTO_BASICO, "COP", "APPROVED", "test"), p1.usuario(), null, null);
        assertThat(estadoPago(p1.referencia())).isEqualTo("aprobado");

        String alterado = legitimo.json(raiz -> EventoPrueba.transaccionDe(raiz).put("reference", p2.referencia()));
        assertOk(webhook(alterado));

        assertSinEfecto(p2);
        assertThat(contarEventos("pago.inconsistente", p2.usuario())).isEqualTo(1);
    }

    @Test
    void laMismaTransaccionNoPuedeAprobarDosPagos() throws Exception {
        Listo p1 = listo();
        Listo p2 = listo();
        String compartida = tx();
        assertOk(webhook(evento(p1).transaccion(compartida).json()));
        EventoPrueba segundo = evento(p2).transaccion(compartida);
        segundo.timestamp = 1_700_000_005L;
        assertOk(webhook(segundo.json()));
        // El segundo evento está firmado con otro timestamp (checksum distinto): solo la unicidad lo frena.
        assertThat(estadoPago(p2.referencia())).isEqualTo("pendiente");
        assertThat(suscripciones(p2.usuario())).isZero();
    }

    // ------------------------------------------------------------ máquina de estados

    @Test
    void rechazoYLuegoAprobadoActiva() throws Exception {
        Listo l = listo();
        String primera = tx();
        assertOk(webhook(evento(l).transaccion(primera).estado("DECLINED").json()));
        assertThat(estadoPago(l.referencia())).isEqualTo("rechazado");
        // La transacción solo se fija al aprobar.
        assertThat(transaccionPago(l.referencia())).isNull();
        assertThat(suscripciones(l.usuario())).isZero();
        assertThat(contarEventos("pago.rechazado", l.usuario())).isEqualTo(1);

        String segunda = tx();
        assertOk(webhook(evento(l).transaccion(segunda).json()));

        assertThat(estadoPago(l.referencia())).isEqualTo("aprobado");
        assertThat(transaccionPago(l.referencia())).isEqualTo(segunda);
        assertThat(suscripcionesActivas(l.usuario())).isEqualTo(1);
        assertThat(contarEventos("pago.aprobado", l.usuario())).isEqualTo(1);
    }

    @Test
    void rechazoYLuegoAprobadoDeLaMismaTransaccionTambienActiva() throws Exception {
        Listo l = listo();
        String id = tx();
        assertOk(webhook(evento(l).transaccion(id).estado("VOIDED").json()));
        assertThat(estadoPago(l.referencia())).isEqualTo("rechazado");
        assertOk(webhook(evento(l).transaccion(id).json()));
        assertThat(estadoPago(l.referencia())).isEqualTo("aprobado");
        assertThat(transaccionPago(l.referencia())).isEqualTo(id);
    }

    @Test
    void aprobadoEsTerminalUnRechazoPosteriorNoLoToca() throws Exception {
        Listo l = listo();
        String aprobada = tx();
        assertOk(webhook(evento(l).transaccion(aprobada).json()));
        java.time.Instant vence = venceEn(l.usuario());

        for (String estado : List.of("DECLINED", "VOIDED", "ERROR", "PENDING")) {
            assertOk(webhook(evento(l).transaccion(tx()).estado(estado).json()));
        }
        assertOk(webhook(evento(l).transaccion(aprobada).estado("DECLINED").json()));

        assertThat(estadoPago(l.referencia())).isEqualTo("aprobado");
        assertThat(transaccionPago(l.referencia())).isEqualTo(aprobada);
        assertThat(venceEn(l.usuario())).isEqualTo(vence);
        assertThat(contarEventos("pago.rechazado", l.usuario())).isZero();
    }

    @Test
    void otraTransaccionAprobadaSobreUnPagoAprobadoSeAuditaYNoActiva() throws Exception {
        Listo l = listo();
        String primera = tx();
        assertOk(webhook(evento(l).transaccion(primera).json()));
        java.time.Instant vence = venceEn(l.usuario());

        assertOk(webhook(evento(l).transaccion(tx()).json()));

        assertThat(transaccionPago(l.referencia())).isEqualTo(primera);
        assertThat(venceEn(l.usuario())).isEqualTo(vence);
        assertThat(suscripciones(l.usuario())).isEqualTo(1);
        assertThat(contarEventos("pago.inconsistente", l.usuario())).isEqualTo(1);
        assertThat(contarEventos("pago.aprobado", l.usuario())).isEqualTo(1);
    }

    @Test
    void pendienteNoCambiaNada() throws Exception {
        Listo l = listo();
        assertOk(webhook(evento(l).estado("PENDING").json()));
        assertSinEfecto(l);
        assertOk(webhook(evento(l).json()));
        assertThat(estadoPago(l.referencia())).isEqualTo("aprobado");
    }

    @Test
    void rechazadoRepetidoSoloSeAuditaUnaVez() throws Exception {
        Listo l = listo();
        assertOk(webhook(evento(l).estado("DECLINED").json()));
        assertOk(webhook(evento(l).transaccion(tx()).estado("ERROR").json()));
        assertThat(estadoPago(l.referencia())).isEqualTo("rechazado");
        assertThat(contarEventos("pago.rechazado", l.usuario())).isEqualTo(1);
    }

    // ------------------------------------------------------------ plan y cuenta

    @Test
    void conElPlanDesactivadoEntreElPagoYLaConfirmacionActivaIgual() throws Exception {
        long u = usuarioDirecto();
        String ref = crearPago(u, "avanzado", MONTO_AVANZADO);
        jdbc.update("UPDATE plan SET activo = false WHERE codigo = 'avanzado'");
        try {
            assertOk(webhook(new EventoPrueba(ref, MONTO_AVANZADO).transaccion(tx()).json()));
        } finally {
            jdbc.update("UPDATE plan SET activo = true WHERE codigo = 'avanzado'");
        }
        assertThat(estadoPago(ref)).isEqualTo("aprobado");
        assertThat(jdbc.queryForObject("SELECT plan_codigo FROM suscripcion WHERE usuario_id = ? AND estado = 'ACTIVA'",
                String.class, u)).isEqualTo("avanzado");
    }

    @Test
    void unUsuarioSuspendidoSeActivaIgual() throws Exception {
        Listo l = listo();
        jdbc.update("UPDATE usuario SET estado = 'suspendido' WHERE id = ?", l.usuario());
        assertOk(webhook(evento(l).json()));
        assertThat(estadoPago(l.referencia())).isEqualTo("aprobado");
        assertThat(suscripcionesActivas(l.usuario())).isEqualTo(1);
    }

    @Test
    void renovarConUnSegundoPagoSumaUnMes() throws Exception {
        long u = usuarioDirecto();
        String r1 = crearPagoBasico(u);
        assertOk(webhook(new EventoPrueba(r1, MONTO_BASICO).transaccion(tx()).json()));
        java.time.Instant primero = venceEn(u);
        assertThat(primero).isEqualTo(java.time.Instant.parse("2027-01-01T15:00:00Z"));

        String r2 = crearPagoBasico(u);
        assertOk(webhook(new EventoPrueba(r2, MONTO_BASICO).transaccion(tx()).json()));

        assertThat(venceEn(u)).isEqualTo(java.time.Instant.parse("2027-02-01T15:00:00Z"));
        assertThat(suscripciones(u)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'suscripcion.activada' "
                + "AND usuario_id = ? ORDER BY id DESC LIMIT 1", String.class, u)).endsWith("renovada");
    }

    // ------------------------------------------------------------ el cuerpo se lee acotado

    @Test
    void sinContentLengthPeroConCuerpoGrandeTambienDa413() throws Exception {
        // MockMvc no puede simular chunked; WebhookHttpRealTest lo prueba contra Tomcat real.
        byte[] grande = new byte[70_000];
        java.util.Arrays.fill(grande, (byte) 'x');
        MvcResult r = mvc.perform(MockMvcRequestBuilders.post("/api/pagos/webhook")
                .contentType(MediaType.APPLICATION_JSON).content(grande)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(413);
    }
}
