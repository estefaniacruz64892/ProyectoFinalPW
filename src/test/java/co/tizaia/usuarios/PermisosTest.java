package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Rol efectivo por suscripcion, @Permiso (401/402/403), vistas por permiso y recalculo por peticion. */
@Import(PermisosTest.ControladorPrueba.class)
class PermisosTest extends PruebaAcceso {

    /** Endpoints de prueba que cubren cada forma de @Permiso (el lote 5 y 6 traen los reales). */
    @RestController
    @RequestMapping("/api/prueba")
    static class ControladorPrueba {

        @GetMapping("/consultar")
        @Permiso(Permisos.CONSULTA_CREAR)
        String consultar() {
            return "\"ok\"";
        }

        @GetMapping(value = "/admin", produces = "application/json")
        @Permiso(Permisos.ADMIN_RESUMEN)
        String admin() {
            return "\"ok\"";
        }

        @GetMapping(value = "/doble", produces = "application/json")
        @Permiso({Permisos.CONSULTA_CREAR, Permisos.ADMIN_USUARIOS})
        String doble() {
            return "\"ok\"";
        }

        @GetMapping(value = "/libre", produces = "application/json")
        String libre() {
            return "\"ok\"";
        }
    }

    private long idDe(String email) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
    }

    private void suscribir(String email, String plan, Instant vence) {
        jdbc.update("INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado) VALUES (?, ?, ?, ?, 'ACTIVA')",
                idDe(email), plan, Timestamp.from(reloj.instant()), Timestamp.from(vence));
    }

    private ClientePrueba conSesion(Cuenta cuenta) throws Exception {
        ClientePrueba nav = cliente();
        assertThat(nav.login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
        return nav;
    }

    private JsonNode yo(ClientePrueba nav) throws Exception {
        return ClientePrueba.json(nav.get("/api/auth/yo"));
    }

    // ------------------------------------------------------------ rol efectivo

    @Test
    void sinSuscripcionElRolEsPendienteConSusTresPermisos() throws Exception {
        ClientePrueba nav = conSesion(cliente().registrar());
        JsonNode yo = yo(nav);
        assertThat(yo.get("rol").asString()).isEqualTo("pendiente");
        assertThat(ClientePrueba.textos(yo.get("permisos")))
                .containsExactly("cuenta.ver", "historial.ver", "pago.realizar");
        assertThat(yo.get("suscripcion").isNull()).isTrue();
    }

    @Test
    void laSuscripcionDaElRolSoloMientrasNoVenceAntesEnYDespues() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        // Dentro del maximo de 8 h de la sesion, para que el rol dependa solo de la suscripcion.
        Instant vence = reloj.instant().plus(Duration.ofHours(2));
        suscribir(cuenta.email(), "basico", vence);

        // Antes de vence_en: rol basico con consulta.crear, sin cerrar sesion.
        JsonNode antes = yo(nav);
        assertThat(antes.get("rol").asString()).isEqualTo("basico");
        assertThat(ClientePrueba.textos(antes.get("permisos"))).containsExactly("consulta.crear", "cuenta.ver",
                "historial.ver", "pago.realizar");
        assertThat(antes.get("suscripcion").get("codigo").asString()).isEqualTo("basico");
        assertThat(antes.get("suscripcion").get("nombre").asString()).isEqualTo("Plan Básico");
        assertThat(antes.get("suscripcion").get("estado").asString()).isEqualTo("ACTIVA");
        assertThat(Instant.parse(antes.get("suscripcion").get("fin").asString())).isEqualTo(vence);
        assertThat(Instant.parse(antes.get("suscripcion").get("inicio").asString())).isEqualTo(reloj.instant());

        // Un instante antes de vencer sigue vigente.
        reloj.fijar(vence.minusSeconds(1));
        assertThat(yo(nav).get("rol").asString()).isEqualTo("basico");

        // En vence_en exacto ya no (vence_en > ahora): pendiente aunque la fila siga ACTIVA.
        reloj.fijar(vence);
        JsonNode enVence = yo(nav);
        assertThat(enVence.get("rol").asString()).isEqualTo("pendiente");
        assertThat(enVence.get("suscripcion").isNull()).isTrue();

        reloj.fijar(vence.plusSeconds(1));
        assertThat(yo(nav).get("rol").asString()).isEqualTo("pendiente");
    }

    @Test
    void elPlanAvanzadoDaRolAvanzadoYUnaCanceladaNoCuenta() throws Exception {
        Cuenta avanzada = cliente().registrar();
        suscribir(avanzada.email(), "avanzado", reloj.instant().plus(Duration.ofDays(5)));
        assertThat(yo(conSesion(avanzada)).get("rol").asString()).isEqualTo("avanzado");

        Cuenta cancelada = cliente().registrar();
        suscribir(cancelada.email(), "basico", reloj.instant().plus(Duration.ofDays(5)));
        jdbc.update("UPDATE suscripcion SET estado = 'CANCELADA', cancelada_en = ? WHERE usuario_id = ?",
                Timestamp.from(reloj.instant()), idDe(cancelada.email()));
        assertThat(yo(conSesion(cancelada)).get("rol").asString()).isEqualTo("pendiente");
    }

    @Test
    void elAdminTieneTodosLosPermisosAunSinSuscripcion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        jdbc.update("UPDATE usuario SET rol = 'admin' WHERE email = ?", cuenta.email());
        JsonNode yo = yo(conSesion(cuenta));
        assertThat(yo.get("rol").asString()).isEqualTo("admin");
        assertThat(ClientePrueba.textos(yo.get("permisos"))).containsExactly("admin.eventos", "admin.permisos",
                "admin.planes", "admin.resumen", "admin.usuarios", "consulta.crear", "cuenta.ver", "historial.ver",
                "pago.realizar");
    }

    @Test
    void ningunPlanLlamadoAdminConcedePrivilegios() throws Exception {
        jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) VALUES ('admin', 'Falso', 'x', 1, true)");
        try {
            Cuenta cuenta = cliente().registrar();
            suscribir(cuenta.email(), "admin", reloj.instant().plus(Duration.ofDays(5)));
            ClientePrueba nav = conSesion(cuenta);
            assertThat(yo(nav).get("rol").asString()).isEqualTo("pendiente");
            assertThat(nav.get("/admin").getResponse().getStatus()).isEqualTo(403);
        } finally {
            jdbc.update("DELETE FROM suscripcion WHERE plan_codigo = 'admin'");
            jdbc.update("DELETE FROM plan WHERE codigo = 'admin'");
        }
    }

    @Test
    void laMatrizSeRecalculaEnCadaPeticion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        suscribir(cuenta.email(), "basico", reloj.instant().plus(Duration.ofDays(5)));
        ClientePrueba nav = conSesion(cuenta);
        assertThat(nav.get("/api/prueba/consultar").getResponse().getStatus()).isEqualTo(200);

        jdbc.update("DELETE FROM rol_permiso WHERE rol = 'basico' AND permiso = 'consulta.crear'");
        try {
            MvcResult r = nav.get("/api/prueba/consultar");
            assertThat(r.getResponse().getStatus()).isEqualTo(403);
            assertThat(ClientePrueba.textos(ClientePrueba.json(r).get("permisos_faltantes"))).containsExactly("consulta.crear");
        } finally {
            jdbc.update("INSERT INTO rol_permiso (rol, permiso) VALUES ('basico', 'consulta.crear')");
        }
        assertThat(nav.get("/api/prueba/consultar").getResponse().getStatus()).isEqualTo(200);
    }

    // ------------------------------------------------------------ 401 / 402 / 403

    @Test
    void sinSesionLaRutaProtegidaEs401() throws Exception {
        assertThat(cliente().get("/api/prueba/consultar").getResponse().getStatus()).isEqualTo(401);
        assertThat(cliente().get("/api/prueba/libre").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void pendienteSinConsultaCrearRecibe402SinEventoDeAcceso() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);

        MvcResult r = nav.get("/api/prueba/consultar");

        assertThat(r.getResponse().getStatus()).isEqualTo(402);
        JsonNode cuerpo = ClientePrueba.json(r);
        assertThat(cuerpo.get("error").asString()).isEqualTo("Necesitas un plan activo para hacer consultas.");
        assertThat(cuerpo.has("permisos_faltantes")).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'acceso.denegado' AND usuario_id = ?",
                Integer.class, idDe(cuenta.email()))).isZero();
    }

    @Test
    void faltaDePermisoDistintaDeConsultaEs403ConPermisosFaltantesYEvento() throws Exception {
        Cuenta cuenta = cliente().registrar();
        suscribir(cuenta.email(), "basico", reloj.instant().plus(Duration.ofDays(5)));
        ClientePrueba nav = conSesion(cuenta);
        assertThat(nav.get("/api/prueba/consultar").getResponse().getStatus()).isEqualTo(200);

        MvcResult r = nav.get("/api/prueba/admin");

        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        JsonNode cuerpo = ClientePrueba.json(r);
        assertThat(cuerpo.get("error").asString()).isEqualTo("No tienes permiso para realizar esta acción.");
        assertThat(ClientePrueba.textos(cuerpo.get("permisos_faltantes"))).containsExactly("admin.resumen");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'acceso.denegado' AND usuario_id = ? AND ip = ?",
                Integer.class, idDe(cuenta.email()), nav.ip())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'acceso.denegado' AND usuario_id = ?",
                String.class, idDe(cuenta.email()))).contains("admin.resumen", "/api/prueba/admin");
    }

    @Test
    void pendienteQueFaltaConsultaYOtroPermisoRecibe402PorQueConsultaEsLaRegla() throws Exception {
        // La regla del contrato es por permiso: pendiente + consulta.crear faltante = 402.
        ClientePrueba nav = conSesion(cliente().registrar());
        assertThat(nav.get("/api/prueba/doble").getResponse().getStatus()).isEqualTo(402);
    }

    @Test
    void conTodosLosPermisosRequeridosPasaYSinAnotacionSoloPideSesion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        jdbc.update("UPDATE usuario SET rol = 'admin' WHERE email = ?", cuenta.email());
        ClientePrueba nav = conSesion(cuenta);
        assertThat(nav.get("/api/prueba/doble").getResponse().getStatus()).isEqualTo(200);
        assertThat(nav.get("/api/prueba/admin").getResponse().getStatus()).isEqualTo(200);
        assertThat(conSesion(cliente().registrar()).get("/api/prueba/libre").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void unaRutaDeApiInexistenteConSesionEs404() throws Exception {
        ClientePrueba nav = conSesion(cliente().registrar());
        MvcResult r = nav.get("/api/no-existe");
        assertThat(r.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void lasRutasPublicasDeApiAunSinControladorNoSon401() throws Exception {
        // GET /api/planes (lote 6) y el webhook (lote 7) son publicos: sin controlador no piden sesion (nunca 401/403).
        assertThat(cliente().get("/api/planes").getResponse().getStatus()).isNotIn(401, 403);
    }

    // ------------------------------------------------------------ vistas

    @Test
    void lasVistasSegunPermisoDan200O403ConLaPlantillaDeError() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);

        for (String ruta : new String[] {"/app", "/historial", "/configuracion"}) {
            assertThat(nav.get(ruta).getResponse().getStatus()).as(ruta).isEqualTo(200);
        }
        MvcResult admin = nav.get("/admin");
        assertThat(admin.getResponse().getStatus()).isEqualTo(403);
        String html = ClientePrueba.texto(admin);
        assertThat(html).contains("No tienes acceso a esta página", "Código 403").doesNotContain("id=\"kpis\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'acceso.denegado' AND usuario_id = ?",
                Integer.class, idDe(cuenta.email()))).isEqualTo(1);

        jdbc.update("UPDATE usuario SET rol = 'admin' WHERE email = ?", cuenta.email());
        MvcResult comoAdmin = nav.get("/admin");
        assertThat(comoAdmin.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.texto(comoAdmin)).contains("id=\"kpis\"");
    }

    @Test
    void laVistaDeLoginConSesionRedirigeAApp() throws Exception {
        ClientePrueba nav = conSesion(cliente().registrar());
        assertThat(nav.get("/login").getResponse().getRedirectedUrl()).isEqualTo("/app");
        assertThat(nav.get("/registro").getResponse().getRedirectedUrl()).isEqualTo("/app");
    }

    @Test
    void laVistaDePlanesReconoceAlUsuarioDeLaSesion() throws Exception {
        ClientePrueba nav = conSesion(cliente().registrar());
        assertThat(ClientePrueba.texto(nav.get("/planes"))).contains("data-autenticado=\"si\"", "Activa tu plan para empezar");
    }

    @Test
    void laSesionCaducadaEnUnaVistaPrivadaRedirigeAlLogin() throws Exception {
        ClientePrueba nav = conSesion(cliente().registrar());
        reloj.avanzar(Duration.ofHours(8));
        MvcResult r = nav.get("/app");
        assertThat(r.getResponse().getStatus()).isEqualTo(302);
        assertThat(r.getResponse().getRedirectedUrl()).isEqualTo("/login?siguiente=%2Fapp");
    }
}
