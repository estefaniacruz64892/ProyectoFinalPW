package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** {@code GET /pagos/resultado}: el retorno consulta a la pasarela y confirma exigiendo el dueño. */
class RetornoPagosTest extends PruebaPagos {

    private static String tx() {
        return "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private String retorno(Sesion s, String id) throws Exception {
        MvcResult r = s.cliente().get("/pagos/resultado?id=" + URLEncoder.encode(id, StandardCharsets.UTF_8));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return ClientePrueba.texto(r);
    }

    private static final String ACTIVO = "¡Tu plan está activo!";
    private static final String RECHAZADO = "El pago fue rechazado";
    private static final String PENDIENTE = "Confirmando tu pago";
    private static final String NO_ENCONTRADO = "No encontramos este pago";

    // ------------------------------------------------------------ estados de la plantilla

    @Test
    void aprobadoActivaElPlanYMuestraElPlan() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");

        String html = retorno(s, id);

        assertThat(html).contains(ACTIVO, "Plan Básico", ref, "Ir a mis consultas");
        assertThat(html).doesNotContain(RECHAZADO, PENDIENTE, NO_ENCONTRADO);
        assertThat(estadoPago(ref)).isEqualTo("aprobado");
        assertThat(transaccionPago(ref)).isEqualTo(id);
        assertThat(suscripcionesActivas(s.id())).isEqualTo(1);
        assertThat(WOMPI.autorizaciones()).containsExactly("Bearer prv_test_prueba");
        // Rastro del retorno: una fila, sin checksum.
        assertThat(jdbc.queryForList("SELECT checksum FROM evento_pago e JOIN pago p ON p.id = e.pago_id "
                + "WHERE p.referencia = ?", String.class, ref)).containsExactly((String) null);
        assertThat(contarEventos("pago.aprobado", s.id())).isEqualTo(1);
    }

    @Test
    void recargarUnPagoYaAprobadoNoConsultaLaRedNiEnsuciaLaTabla() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");
        retorno(s, id);
        assertThat(WOMPI.peticiones()).isEqualTo(1);
        java.time.Instant vence = venceEn(s.id());

        for (int i = 0; i < 3; i++) {
            assertThat(retorno(s, id)).contains(ACTIVO);
        }

        assertThat(WOMPI.peticiones()).isEqualTo(1);
        assertThat(eventosPago(ref)).isEqualTo(1);
        assertThat(venceEn(s.id())).isEqualTo(vence);
    }

    @Test
    void rechazadoSeMuestraYSeGuardaSinFijarLaTransaccion() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "DECLINED");

        assertThat(retorno(s, id)).contains(RECHAZADO, "Intentar de nuevo").doesNotContain(ACTIVO);

        assertThat(estadoPago(ref)).isEqualTo("rechazado");
        assertThat(transaccionPago(ref)).isNull();
        assertThat(suscripciones(s.id())).isZero();
        assertThat(eventosPago(ref)).isEqualTo(1);

        // Recargar lo mismo: consulta de nuevo pero no hay cambio, así que no se agrega otra fila.
        assertThat(retorno(s, id)).contains(RECHAZADO);
        assertThat(eventosPago(ref)).isEqualTo(1);
        assertThat(contarEventos("pago.rechazado", s.id())).isEqualTo(1);
    }

    @Test
    void pendienteSeMuestraYNoCambiaNada() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "PENDING");

        assertThat(retorno(s, id)).contains(PENDIENTE, "data-recargar");

        assertThat(estadoPago(ref)).isEqualTo("pendiente");
        assertThat(eventosPago(ref)).isZero();
        assertThat(suscripciones(s.id())).isZero();
    }

    @Test
    void noEncontradoCuandoLaPasarelaNoConoceLaTransaccion() throws Exception {
        Sesion s = registrado();
        assertThat(retorno(s, "tx-desconocida-1")).contains(NO_ENCONTRADO, "Volver a planes");
    }

    @Test
    void sinIdSeMuestraElFormulario() throws Exception {
        Sesion s = registrado();
        MvcResult r = s.cliente().get("/pagos/resultado");
        String html = ClientePrueba.texto(r);
        assertThat(html).contains("Id de transacción de Wompi", "name=\"id\"", "method=\"get\"")
                .doesNotContain("Los pagos no están configurados");
        assertThat(WOMPI.peticiones()).isZero();
    }

    @Test
    void sinSesionRedirigeAlLoginConservandoElId() throws Exception {
        MvcResult r = cliente().get("/pagos/resultado?id=tx-1-2");
        assertThat(r.getResponse().getStatus()).isEqualTo(302);
        assertThat(r.getResponse().getRedirectedUrl()).isEqualTo("/login?siguiente=%2Fpagos%2Fresultado%3Fid%3Dtx-1-2");
        assertThat(WOMPI.peticiones()).isZero();
    }

    // ------------------------------------------------------------ rechazo y luego aprobado

    @Test
    void unIntentoRechazadoYOtroAprobadoConLaMismaReferenciaActiva() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String primera = tx();
        String segunda = tx();
        WOMPI.transaccion(primera, ref, MONTO_BASICO, "COP", "DECLINED");
        WOMPI.transaccion(segunda, ref, MONTO_BASICO, "COP", "APPROVED");

        assertThat(retorno(s, primera)).contains(RECHAZADO);
        assertThat(retorno(s, segunda)).contains(ACTIVO);

        assertThat(estadoPago(ref)).isEqualTo("aprobado");
        assertThat(transaccionPago(ref)).isEqualTo(segunda);
        assertThat(suscripcionesActivas(s.id())).isEqualTo(1);
        // Aprobado es terminal: volver a ver el rechazo no lo cambia.
        assertThat(retorno(s, primera)).contains(RECHAZADO);
        assertThat(estadoPago(ref)).isEqualTo("aprobado");
    }

    // ------------------------------------------------------------ dueño, ids y datos

    @Test
    void elRetornoDeOtroUsuarioSeTrataComoInexistente() throws Exception {
        Sesion dueno = registrado();
        Sesion intruso = registrado();
        String ref = crearPagoBasico(dueno.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");

        assertThat(retorno(intruso, id)).contains(NO_ENCONTRADO).doesNotContain(ACTIVO, ref);

        assertThat(estadoPago(ref)).isEqualTo("pendiente");
        assertThat(suscripciones(dueno.id())).isZero();
        assertThat(suscripciones(intruso.id())).isZero();
        assertThat(contarEventos("pago.inconsistente", intruso.id())).isEqualTo(1);

        // Y un pago ya aprobado del dueño tampoco se le muestra al intruso por el atajo local.
        assertThat(retorno(dueno, id)).contains(ACTIVO);
        assertThat(retorno(intruso, id)).contains(NO_ENCONTRADO).doesNotContain(ACTIVO);
    }

    @Test
    void idsMaliciososSeTratanComoNoEncontradosSinTocarLaRed() throws Exception {
        Sesion s = registrado();
        for (String id : List.of("../etc/passwd", "a b", "x".repeat(65), "<script>alert(1)</script>",
                "a/b", "a?b=c", "%2e%2e", "tx-1\n2", "'; DROP TABLE pago;--")) {
            String html = retorno(s, id);
            assertThat(html).as(id).contains(NO_ENCONTRADO);
            assertThat(html).as(id).doesNotContain("<script>alert", "DROP TABLE");
        }
        assertThat(WOMPI.peticiones()).isZero();
    }

    @Test
    void unIdConEspaciosAlrededorSeRecorta() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");
        // Espacios codificados como %20 (URI directa: sin plantilla que vuelva a codificar).
        MvcResult r = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get(java.net.URI.create("/pagos/resultado?id=%20%20" + id + "%20")).session(s.cliente().sesion()))
                .andReturn();
        assertThat(ClientePrueba.texto(r)).contains(ACTIVO);
    }

    @Test
    void unaReferenciaDesconocidaOUnMontoDistintoNoActivan() throws Exception {
        Sesion s = registrado();
        String desconocida = tx();
        WOMPI.transaccion(desconocida, "TZ-" + "b".repeat(32), MONTO_BASICO, "COP", "APPROVED");
        assertThat(retorno(s, desconocida)).contains(NO_ENCONTRADO);

        String ref = crearPagoBasico(s.id());
        String barato = tx();
        WOMPI.transaccion(barato, ref, 100L, "COP", "APPROVED");
        assertThat(retorno(s, barato)).contains(NO_ENCONTRADO).doesNotContain(ACTIVO);

        String otraMoneda = tx();
        WOMPI.transaccion(otraMoneda, ref, MONTO_BASICO, "USD", "APPROVED");
        assertThat(retorno(s, otraMoneda)).contains(NO_ENCONTRADO).doesNotContain(ACTIVO);

        assertThat(estadoPago(ref)).isEqualTo("pendiente");
        assertThat(suscripciones(s.id())).isZero();
        assertThat(contarEventos("pago.inconsistente", s.id())).isEqualTo(3);
    }

    // ------------------------------------------------------------ fallos de la pasarela

    @Test
    void siLaPasarelaFallaSeMuestraPendienteYLaVistaNoSeRompe() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String destino = tx();
        WOMPI.transaccion(destino, ref, MONTO_BASICO, "COP", "APPROVED");

        String http500 = tx();
        WOMPI.responder(http500, 500, "{\"error\":\"boom\"}");
        String http401 = tx();
        WOMPI.responder(http401, 401, "{}");
        String json = tx();
        WOMPI.responder(json, 200, "{\"data\":{");
        String redireccion = tx();
        WOMPI.redirigir(redireccion, WOMPI.urlApi() + "/transactions/" + destino);
        String gigante = tx();
        WOMPI.gigante(gigante, 200_000);
        String idDistinto = tx();
        WOMPI.responder(idDistinto, 200, "{\"data\":{\"id\":\"otro\",\"reference\":\"" + ref
                + "\",\"amount_in_cents\":" + MONTO_BASICO + ",\"currency\":\"COP\",\"status\":\"APPROVED\"}}");

        for (String id : List.of(http500, http401, json, redireccion, gigante, idDistinto)) {
            assertThat(retorno(s, id)).as(id).contains(PENDIENTE).doesNotContain(ACTIVO);
        }
        assertThat(estadoPago(ref)).isEqualTo("pendiente");
        assertThat(suscripciones(s.id())).isZero();
        // La redirección no se siguió: nunca se pidió el destino.
        assertThat(WOMPI.rutas()).doesNotContain("/v1/transactions/" + destino);
    }

    // ------------------------------------------------------------ límite

    @Test
    void despuesDe60ConsultasEnQuinceMinutosMuestraPendienteSinConsultar() throws Exception {
        Sesion s = registrado();
        String id = tx();
        WOMPI.transaccion(id, crearPagoBasico(s.id()), MONTO_BASICO, "COP", "PENDING");

        for (int i = 0; i < 60; i++) {
            assertThat(retorno(s, id)).contains(PENDIENTE);
        }
        assertThat(WOMPI.peticiones()).isEqualTo(60);

        assertThat(retorno(s, id)).contains(PENDIENTE);
        assertThat(retorno(s, id)).contains(PENDIENTE);
        assertThat(WOMPI.peticiones()).isEqualTo(60);

        // Otro usuario sigue pudiendo consultar (la transacción no es suya: no encontrada).
        retorno(registrado(), id);
        assertThat(WOMPI.peticiones()).isEqualTo(61);

        reloj.avanzar(Duration.ofMinutes(16));
        retorno(s, id);
        assertThat(WOMPI.peticiones()).isEqualTo(62);
    }

    @Test
    void elLimiteNoImpideVerUnPagoYaAprobado() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");
        retorno(s, id);
        String otro = tx();
        WOMPI.transaccion(otro, "TZ-" + "d".repeat(32), MONTO_BASICO, "COP", "PENDING");
        for (int i = 0; i < 61; i++) {
            retorno(s, otro);
        }
        assertThat(retorno(s, id)).contains(ACTIVO);
    }

    // ------------------------------------------------------------ acceso inmediato

    private MvcResult crearConsulta(Sesion s) throws Exception {
        return s.cliente().post("/api/casos", Map.of("texto", "¿Puedo suspender a un estudiante?"));
    }

    @Test
    void pagarDaAccesoInmediatoEnLaMismaSesionPorRetorno() throws Exception {
        Sesion s = registrado();
        assertThat(crearConsulta(s).getResponse().getStatus()).isEqualTo(402);

        String url = ClientePrueba.json(s.cliente().post("/api/pagos/checkout", Map.of("plan", "basico")))
                .get("url").asString();
        String ref = parametros(url).get("reference");
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");
        assertThat(retorno(s, id)).contains(ACTIVO);

        assertThat(crearConsulta(s).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void pagarDaAccesoInmediatoEnLaMismaSesionPorWebhook() throws Exception {
        Sesion s = registrado();
        assertThat(crearConsulta(s).getResponse().getStatus()).isEqualTo(402);

        String url = ClientePrueba.json(s.cliente().post("/api/pagos/checkout", Map.of("plan", "basico")))
                .get("url").asString();
        String ref = parametros(url).get("reference");
        assertThat(webhook(new EventoPrueba(ref, MONTO_BASICO).transaccion(tx()).json()).getResponse().getStatus())
                .isEqualTo(200);

        assertThat(crearConsulta(s).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void renovarDesdeElRetornoSumaUnMes() throws Exception {
        Sesion s = registrado();
        String r1 = crearPagoBasico(s.id());
        String t1 = tx();
        WOMPI.transaccion(t1, r1, MONTO_BASICO, "COP", "APPROVED");
        retorno(s, t1);
        java.time.Instant primero = venceEn(s.id());

        String r2 = crearPagoBasico(s.id());
        String t2 = tx();
        WOMPI.transaccion(t2, r2, MONTO_BASICO, "COP", "APPROVED");
        retorno(s, t2);

        assertThat(venceEn(s.id())).isEqualTo(java.time.Instant.parse("2027-02-01T15:00:00Z"));
        assertThat(primero).isEqualTo(java.time.Instant.parse("2027-01-01T15:00:00Z"));
        assertThat(suscripciones(s.id())).isEqualTo(1);
    }
}
