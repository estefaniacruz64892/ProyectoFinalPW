package co.tizaia.admin;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Edición de planes por el admin. */
class AdminPlanesTest extends PruebaAdmin {

    private static final String BASICO = "/api/admin/planes/basico";

    private JsonNode plan(Sesion admin, String codigo) throws Exception {
        for (JsonNode p : cuerpo(admin.nav().get("/api/admin/planes")).get("planes")) {
            if (p.get("codigo").asString().equals(codigo)) {
                return p;
            }
        }
        throw new AssertionError("No aparece " + codigo);
    }

    private int eventosPlan(long adminId) {
        return eventos("plan.cambiado", adminId);
    }

    @Test
    void listaTodosLosPlanesPorPrecioIncluidosLosInactivos() throws Exception {
        Sesion admin = admin();
        assertThat(estado(admin.nav().patch("/api/admin/planes/avanzado", Map.of("activo", false)))).isEqualTo(200);
        jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) "
                + "VALUES ('zz_barato', 'Barato', 'Plan de prueba', 5000, true)");
        try {
            JsonNode planes = cuerpo(admin.nav().get("/api/admin/planes")).get("planes");
            List<String> codigos = new java.util.ArrayList<>();
            planes.forEach(p -> codigos.add(p.get("codigo").asString()));
            assertThat(codigos).containsSubsequence("zz_barato", "basico", "avanzado");
            assertThat(plan(admin, "avanzado").get("activo").asBoolean()).isFalse();
            assertThat(plan(admin, "basico").get("precio_cop").asLong()).isEqualTo(20000);
            // El catálogo público sigue mostrando solo los activos.
            JsonNode publico = ClientePrueba.json(cliente().get("/api/planes")).get("planes");
            assertThat(publico.toString()).doesNotContain("\"avanzado\"");
        } finally {
            jdbc.update("DELETE FROM plan WHERE codigo = 'zz_barato'");
        }
    }

    @Test
    void cambiaSoloLosCamposPresentesYAuditaElCambio() throws Exception {
        Sesion admin = admin();
        int eventos = eventosPlan(admin.id());

        MvcResult r = admin.nav().patch(BASICO, Map.of("precio_cop", 25000, "nombre", "  Plan Básico Plus  "));

        assertThat(estado(r)).isEqualTo(200);
        assertThat(ClientePrueba.texto(r)).isEqualTo("{\"ok\":true}");
        JsonNode p = plan(admin, "basico");
        assertThat(p.get("nombre").asString()).isEqualTo("Plan Básico Plus");
        assertThat(p.get("precio_cop").asLong()).isEqualTo(25000);
        assertThat(p.get("descripcion").asString()).isEqualTo("Consultas jurídicas con historial cifrado.");
        assertThat(p.get("activo").asBoolean()).isTrue();
        assertThat(eventosPlan(admin.id())).isEqualTo(eventos + 1);
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'plan.cambiado' AND usuario_id = ?",
                String.class, admin.id())).isEqualTo("plan=basico nombre, precio_cop 20000->25000");
        // La vista pública ya lo refleja.
        assertThat(ClientePrueba.json(cliente().get("/api/planes")).get("planes").toString())
                .contains("\"precio_cop\":25000").contains("Plan Básico Plus");
    }

    @Test
    void sinCambiosRealesNoHayEvento() throws Exception {
        Sesion admin = admin();
        int eventos = eventosPlan(admin.id());
        assertThat(estado(admin.nav().patch(BASICO, Map.of()))).isEqualTo(200);
        assertThat(estado(admin.nav().patch(BASICO, Map.of("precio_cop", 20000, "activo", true)))).isEqualTo(200);
        assertThat(eventosPlan(admin.id())).isEqualTo(eventos);
    }

    @Test
    void validaCadaCampoPresente() throws Exception {
        Sesion admin = admin();
        Map<String, Object> largoNombre = Map.of("nombre", "n".repeat(81));
        Map<String, Object> largoDescripcion = Map.of("descripcion", "d".repeat(401));
        List<Object[]> casos = List.of(
                new Object[] {largoNombre, "nombre"},
                new Object[] {Map.of("nombre", "   "), "nombre"},
                new Object[] {Map.of("nombre", 5), "nombre"},
                new Object[] {Map.of("nombre", "con\ncontrol"), "nombre"},
                new Object[] {largoDescripcion, "descripcion"},
                new Object[] {Map.of("descripcion", ""), "descripcion"},
                new Object[] {Map.of("precio_cop", -1), "precio_cop"},
                new Object[] {Map.of("precio_cop", 100_000_001), "precio_cop"},
                new Object[] {Map.of("precio_cop", 1.5), "precio_cop"},
                new Object[] {Map.of("precio_cop", "20000"), "precio_cop"},
                new Object[] {"{\"precio_cop\":null}", "precio_cop"},
                new Object[] {"{\"precio_cop\":99999999999999999999}", "precio_cop"},
                new Object[] {Map.of("activo", "si"), "activo"},
                new Object[] {"{\"activo\":null}", "activo"},
                new Object[] {Map.of("codigo", "otro"), "codigo"},
                new Object[] {Map.of("precio_cop", 0), "precio_cop"});
        for (Object[] caso : casos) {
            MvcResult r = admin.nav().patch(BASICO, caso[0]);
            assertThat(estado(r)).as(String.valueOf(caso[0])).isEqualTo(400);
            assertThat(cuerpo(r).get("campos").get((String) caso[1]).asString()).as(String.valueOf(caso[0])).isNotBlank();
        }
        // Ningún intento cambió el plan.
        JsonNode p = plan(admin, "basico");
        assertThat(p.get("nombre").asString()).isEqualTo("Plan Básico");
        assertThat(p.get("precio_cop").asLong()).isEqualTo(20000);
        assertThat(eventosPlan(admin.id())).isZero();
        // JSON roto y cuerpo que no es objeto.
        assertThat(estado(admin.nav().patch(BASICO, "{"))).isEqualTo(400);
        assertThat(estado(admin.nav().patch(BASICO, "[]"))).isEqualTo(400);
    }

    @Test
    void elLimiteDePrecioYElPrecioCeroSoloSiEstaInactivo() throws Exception {
        Sesion admin = admin();
        assertThat(estado(admin.nav().patch(BASICO, Map.of("precio_cop", 100_000_000)))).isEqualTo(200);
        // precio 0 con el plan activo: no; inactivo y gratis: sí; reactivarlo sin precio: no.
        assertThat(estado(admin.nav().patch(BASICO, Map.of("precio_cop", 0)))).isEqualTo(400);
        Map<String, Object> cierre = new LinkedHashMap<>();
        cierre.put("precio_cop", 0);
        cierre.put("activo", false);
        assertThat(estado(admin.nav().patch(BASICO, cierre))).isEqualTo(200);
        MvcResult reactivar = admin.nav().patch(BASICO, Map.of("activo", true));
        assertThat(estado(reactivar)).isEqualTo(400);
        assertThat(cuerpo(reactivar).get("campos").get("precio_cop").asString()).isNotBlank();
        assertThat(plan(admin, "basico").get("activo").asBoolean()).isFalse();
    }

    @Test
    void planInexistenteDa404() throws Exception {
        Sesion admin = admin();
        assertThat(estado(admin.nav().patch("/api/admin/planes/no_existe", Map.of("precio_cop", 1000)))).isEqualTo(404);
    }

    @Test
    void elPrecioNuevoNoAlteraLosPagosYaCreadosPeroSiLosNuevos() throws Exception {
        Sesion admin = admin();
        Sesion comprador = pendiente();
        String referencia = "TZ-" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO pago (usuario_id, plan_codigo, referencia, monto_centavos, moneda, estado, creado, actualizado) "
                + "VALUES (?, 'basico', ?, 2000000, 'COP', 'pendiente', ?, ?)", comprador.id(), referencia,
                Timestamp.from(reloj.instant()), Timestamp.from(reloj.instant()));

        assertThat(estado(admin.nav().patch(BASICO, Map.of("precio_cop", 25000)))).isEqualTo(200);

        assertThat(jdbc.queryForObject("SELECT monto_centavos FROM pago WHERE referencia = ?", Long.class, referencia))
                .isEqualTo(2_000_000L);
        assertThat(estado(comprador.nav().post("/api/pagos/checkout", Map.of("plan", "basico")))).isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT monto_centavos FROM pago WHERE usuario_id = ? AND referencia <> ?",
                Long.class, comprador.id(), referencia)).containsExactly(2_500_000L);
    }
}
