package co.tizaia.admin;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.suscripciones.ServicioSuscripciones;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Activación y cancelación manual de planes por el administrador. */
class AdminSuscripcionTest extends PruebaAdmin {

    private static String url(long id) {
        return "/api/admin/usuarios/" + id + "/suscripcion";
    }

    private static Instant meses(Instant desde, int n) {
        return ZonedDateTime.ofInstant(desde, ServicioSuscripciones.ZONA).plusMonths(n).toInstant();
    }

    private int estadoConsulta(Sesion s) throws Exception {
        return estado(s.nav().post("/api/casos", Map.of("texto", "Consulta de prueba")));
    }

    @Test
    void activarAUsuarioSinPlanLoDejaConsultarYAudita() throws Exception {
        Sesion admin = admin();
        Sesion usuario = pendiente();
        assertThat(estadoConsulta(usuario)).isEqualTo(402);

        MvcResult r = admin.nav().post(url(usuario.id()), Map.of("plan", "basico", "meses", 3, "nota", "Transferencia 123"));

        assertThat(estado(r)).isEqualTo(200);
        assertThat(cuerpo(r).get("plan").asString()).isEqualTo("basico");
        Instant vence = Instant.parse(cuerpo(r).get("vence_en").asString());
        assertThat(vence).isEqualTo(meses(reloj.instant(), 3));
        assertThat(estadoConsulta(usuario)).isEqualTo(201);
        String detalle = jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'suscripcion.activada' AND usuario_id = ?",
                String.class, usuario.id());
        assertThat(detalle).contains("Activación manual por admin " + admin.id() + ": plan basico, 3 meses")
                .contains("nota=Transferencia 123");
        assertThat(cuerpo(admin.nav().get("/api/admin/usuarios")).toString()).contains("\"rol\":\"basico\"");
    }

    @Test
    void extenderSumaMesesAlVencimientoVigente() throws Exception {
        Sesion admin = admin();
        Sesion usuario = pendiente();
        Instant actual = reloj.instant().plus(Duration.ofDays(10));
        suscribir(usuario.id(), "basico", actual);

        MvcResult r = admin.nav().post(url(usuario.id()), Map.of("plan", "basico", "meses", 2));

        assertThat(estado(r)).isEqualTo(200);
        assertThat(Instant.parse(cuerpo(r).get("vence_en").asString())).isEqualTo(meses(actual, 2));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM suscripcion WHERE usuario_id = ? AND estado = 'ACTIVA'",
                Integer.class, usuario.id())).isEqualTo(1);
    }

    @Test
    void otroPlanVigenteSeReemplazaDesdeAhora() throws Exception {
        Sesion admin = admin();
        Sesion usuario = basico();

        MvcResult r = admin.nav().post(url(usuario.id()), Map.of("plan", "avanzado", "meses", 1));

        assertThat(estado(r)).isEqualTo(200);
        assertThat(Instant.parse(cuerpo(r).get("vence_en").asString())).isEqualTo(meses(reloj.instant(), 1));
        assertThat(jdbc.queryForObject("SELECT plan_codigo FROM suscripcion WHERE usuario_id = ? AND estado = 'ACTIVA'",
                String.class, usuario.id())).isEqualTo("avanzado");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM suscripcion WHERE usuario_id = ? AND estado = 'CANCELADA'",
                Integer.class, usuario.id())).isEqualTo(1);
    }

    @Test
    void unUsuarioNoAdminRecibe403() throws Exception {
        Sesion usuario = basico();
        Sesion otro = pendiente();
        assertThat(estado(usuario.nav().post(url(otro.id()), Map.of("plan", "basico", "meses", 1)))).isEqualTo(403);
        assertThat(estado(usuario.nav().delete(url(otro.id())))).isEqualTo(403);
    }

    @Test
    void planInexistenteOInactivoDa400() throws Exception {
        Sesion admin = admin();
        Sesion usuario = pendiente();
        assertThat(estado(admin.nav().post(url(usuario.id()), Map.of("plan", "inexistente", "meses", 1)))).isEqualTo(400);
        jdbc.update("UPDATE plan SET activo = false WHERE codigo = 'avanzado'");
        MvcResult r = admin.nav().post(url(usuario.id()), Map.of("plan", "avanzado", "meses", 1));
        assertThat(estado(r)).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM suscripcion WHERE usuario_id = ?", Integer.class, usuario.id()))
                .isZero();
    }

    @Test
    void mesesNotaYCamposInvalidosDan400() throws Exception {
        Sesion admin = admin();
        Sesion usuario = pendiente();
        for (Object cuerpo : new Object[] {Map.of("plan", "basico", "meses", 0), Map.of("plan", "basico", "meses", 13),
                Map.of("plan", "basico", "meses", "2"), Map.of("plan", "basico", "meses", 1.5), Map.of("plan", "basico"),
                Map.of("meses", 1), Map.of("plan", "basico", "meses", 1, "nota", "x".repeat(201)),
                Map.of("plan", "basico", "meses", 1, "nota", 5), Map.of("plan", "basico", "meses", 1, "rol", "admin"),
                "{"}) {
            assertThat(estado(admin.nav().post(url(usuario.id()), cuerpo))).as(String.valueOf(cuerpo)).isEqualTo(400);
        }
        assertThat(estadoConsulta(usuario)).isEqualTo(402);
    }

    @Test
    void usuarioSuspendidoInexistenteOAdminDanError() throws Exception {
        Sesion admin = admin();
        Sesion suspendido = pendiente();
        jdbc.update("UPDATE usuario SET estado = 'suspendido' WHERE id = ?", suspendido.id());
        assertThat(estado(admin.nav().post(url(suspendido.id()), Map.of("plan", "basico", "meses", 1)))).isEqualTo(409);
        assertThat(estado(admin.nav().post(url(987654321L), Map.of("plan", "basico", "meses", 1)))).isEqualTo(404);
        Sesion otroAdmin = admin();
        assertThat(estado(admin.nav().post(url(otroAdmin.id()), Map.of("plan", "basico", "meses", 1)))).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM suscripcion WHERE usuario_id IN (?, ?)", Integer.class,
                suspendido.id(), otroAdmin.id())).isZero();
    }

    @Test
    void cancelarQuitaElAccesoYAudita() throws Exception {
        Sesion admin = admin();
        Sesion usuario = basico();
        assertThat(estadoConsulta(usuario)).isEqualTo(201);

        MvcResult r = admin.nav().delete(url(usuario.id()));

        assertThat(estado(r)).isEqualTo(200);
        assertThat(estadoConsulta(usuario)).isEqualTo(402);
        assertThat(jdbc.queryForObject("SELECT estado FROM suscripcion WHERE usuario_id = ?", String.class, usuario.id()))
                .isEqualTo("CANCELADA");
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'suscripcion.cancelada' AND usuario_id = ?",
                String.class, usuario.id())).contains("Cancelación manual por admin " + admin.id());
        // Ya no hay nada que cancelar.
        assertThat(estado(admin.nav().delete(url(usuario.id())))).isEqualTo(409);
        assertThat(estado(admin.nav().delete(url(987654321L)))).isEqualTo(404);
    }
}
