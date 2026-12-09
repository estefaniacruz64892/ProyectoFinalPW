package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** {@code POST /api/pagos/checkout}: permisos, CSRF, validaciones, URL exacta y límites. */
class CheckoutApiTest extends PruebaPagos {

    private MvcResult checkout(Sesion s, Object cuerpo) throws Exception {
        return s.cliente().post("/api/pagos/checkout", cuerpo);
    }

    @Test
    void creaElPagoPendienteYDevuelveLaUrlExactaSinCorreo() throws Exception {
        Sesion s = registrado();

        MvcResult r = checkout(s, Map.of("plan", "basico"));

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String url = ClientePrueba.json(r).get("url").asString();
        Map<String, String> p = parametros(url);
        String referencia = p.get("reference");
        assertThat(referencia).matches("^TZ-[0-9a-f]{32}$");
        assertThat(url).startsWith("https://checkout.wompi.co/p/?");
        assertThat(nombres(url)).containsExactly("public-key", "currency", "amount-in-cents", "reference",
                "signature:integrity", "redirect-url");
        assertThat(p).containsEntry("public-key", "pub_test_prueba").containsEntry("currency", "COP")
                .containsEntry("amount-in-cents", "2000000")
                .containsEntry("redirect-url", "http://localhost:8080/pagos/resultado")
                .containsEntry("signature:integrity",
                        EventoPrueba.sha256(referencia + "2000000" + "COP" + EventoPrueba.SECRETO_INTEGRIDAD));
        assertThat(url).doesNotContain(s.email(), "@", "email", "prv_test_prueba", "integridad_prueba",
                "eventos_prueba");

        Map<String, Object> pago = pago(referencia);
        assertThat(pago).containsEntry("usuario_id", s.id()).containsEntry("plan_codigo", "basico")
                .containsEntry("monto_centavos", 2_000_000L).containsEntry("moneda", "COP")
                .containsEntry("estado", "pendiente");
        assertThat(pago.get("transaccion")).isNull();
        assertThat(contarEventos("pago.creado", s.id())).isEqualTo(1);
        // El detalle no lleva la referencia (liga eventos con pagos).
        String detalle = jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'pago.creado' "
                + "AND usuario_id = ?", String.class, s.id());
        assertThat(detalle).doesNotContain(referencia).contains("plan=basico", "monto_centavos=2000000");
    }

    @Test
    void elPlanAvanzadoCobraSuPrecioPorCien() throws Exception {
        Sesion s = registrado();
        String url = ClientePrueba.json(checkout(s, Map.of("plan", "avanzado"))).get("url").asString();
        assertThat(parametros(url)).containsEntry("amount-in-cents", "10000000");
    }

    @Test
    void cadaSolicitudGeneraUnaReferenciaDistinta() throws Exception {
        Sesion s = registrado();
        String a = parametros(ClientePrueba.json(checkout(s, Map.of("plan", "basico"))).get("url").asString())
                .get("reference");
        String b = parametros(ClientePrueba.json(checkout(s, Map.of("plan", "basico"))).get("url").asString())
                .get("reference");
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void sinSesionDa401() throws Exception {
        MvcResult r = cliente().post("/api/pagos/checkout", Map.of("plan", "basico"));
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void sinTokenCsrfDa403() throws Exception {
        Sesion s = registrado();
        MvcResult r = s.cliente().postSinCsrf("/api/pagos/checkout", Map.of("plan", "basico"));
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                .isZero();
    }

    @Test
    void sinElPermisoPagoRealizarDa403ConPermisosFaltantes() throws Exception {
        Sesion s = registrado();
        jdbc.update("DELETE FROM rol_permiso WHERE rol = 'pendiente' AND permiso = 'pago.realizar'");
        try {
            MvcResult r = checkout(s, Map.of("plan", "basico"));
            assertThat(r.getResponse().getStatus()).isEqualTo(403);
            JsonNode json = ClientePrueba.json(r);
            assertThat(ClientePrueba.textos(json.get("permisos_faltantes"))).containsExactly("pago.realizar");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                    .isZero();
        } finally {
            jdbc.update("INSERT INTO rol_permiso (rol, permiso) VALUES ('pendiente', 'pago.realizar')");
        }
    }

    @Test
    void elAdminRecibe409() throws Exception {
        Sesion s = registrado();
        jdbc.update("UPDATE usuario SET rol = 'admin', version_seguridad = version_seguridad WHERE id = ?", s.id());
        MvcResult r = checkout(s, Map.of("plan", "basico"));
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(ClientePrueba.json(r).get("error").asString())
                .isEqualTo("La cuenta de administración no necesita un plan.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                .isZero();
    }

    @Test
    void planInexistenteMalFormadoOAusenteDa400() throws Exception {
        Sesion s = registrado();
        for (Object cuerpo : List.of(Map.of("plan", "no-existe"), Map.of("plan", "BASICO"), Map.of("plan", ""),
                Map.of("plan", "../x"), Map.of("otro", "x"), "{}", "[]", "no es json")) {
            MvcResult r = checkout(s, cuerpo);
            assertThat(r.getResponse().getStatus()).as(String.valueOf(cuerpo)).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                .isZero();
    }

    @Test
    void planInactivoDa400() throws Exception {
        Sesion s = registrado();
        jdbc.update("UPDATE plan SET activo = false WHERE codigo = 'avanzado'");
        try {
            assertThat(checkout(s, Map.of("plan", "avanzado")).getResponse().getStatus()).isEqualTo(400);
        } finally {
            jdbc.update("UPDATE plan SET activo = true WHERE codigo = 'avanzado'");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                .isZero();
    }

    @Test
    void planConPrecioCeroDa400() throws Exception {
        Sesion s = registrado();
        jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) "
                + "VALUES ('gratis_prueba', 'Gratis', 'Sin costo', 0, true)");
        try {
            assertThat(checkout(s, Map.of("plan", "gratis_prueba")).getResponse().getStatus()).isEqualTo(400);
        } finally {
            jdbc.update("DELETE FROM plan WHERE codigo = 'gratis_prueba'");
        }
    }

    @Test
    void unPrecioQueDesbordaAlMultiplicarDa400() throws Exception {
        Sesion s = registrado();
        jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) "
                + "VALUES ('enorme_prueba', 'Enorme', 'Desborda', 9223372036854775807, true)");
        try {
            MvcResult r = checkout(s, Map.of("plan", "enorme_prueba"));
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
        } finally {
            jdbc.update("DELETE FROM plan WHERE codigo = 'enorme_prueba'");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                .isZero();
    }

    @Test
    void elUndecimoCheckoutEnQuinceMinutosDa429YLaVentanaSeRenueva() throws Exception {
        Sesion s = registrado();
        for (int i = 0; i < 10; i++) {
            assertThat(checkout(s, Map.of("plan", "basico")).getResponse().getStatus()).as("n.º " + i).isEqualTo(200);
        }
        MvcResult r = checkout(s, Map.of("plan", "basico"));
        assertThat(r.getResponse().getStatus()).isEqualTo(429);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                .isEqualTo(10);

        // Otro usuario (otra IP) no se ve afectado.
        assertThat(checkout(registrado(), Map.of("plan", "basico")).getResponse().getStatus()).isEqualTo(200);

        reloj.avanzar(java.time.Duration.ofMinutes(16));
        assertThat(checkout(s, Map.of("plan", "basico")).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void lasSolicitudesInvalidasTambienCuentanParaElLimite() throws Exception {
        Sesion s = registrado();
        for (int i = 0; i < 10; i++) {
            assertThat(checkout(s, Map.of("plan", "no-existe")).getResponse().getStatus()).isEqualTo(400);
        }
        assertThat(checkout(s, Map.of("plan", "basico")).getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void laFechaDelPagoVieneDelReloj() throws Exception {
        Sesion s = registrado();
        String referencia = parametros(ClientePrueba.json(checkout(s, Map.of("plan", "basico"))).get("url")
                .asString()).get("reference");
        assertThat(jdbc.queryForObject("SELECT creado FROM pago WHERE referencia = ?", Timestamp.class, referencia)
                .toInstant()).isEqualTo(reloj.instant());
    }
}
