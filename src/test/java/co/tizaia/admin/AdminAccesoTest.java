package co.tizaia.admin;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Permisos por endpoint, 401, CSRF, formas JSON exactas y que no se filtren secretos. */
class AdminAccesoTest extends PruebaAdmin {

    private record Ruta(String metodo, String url, Object cuerpo, String permiso) {
    }

    private static List<Ruta> rutas(long idUsuario) {
        return List.of(
                new Ruta("GET", "/api/admin/resumen", null, "admin.resumen"),
                new Ruta("GET", "/api/admin/usuarios", null, "admin.usuarios"),
                new Ruta("PATCH", "/api/admin/usuarios/" + idUsuario, Map.of("estado", "activo"), "admin.usuarios"),
                new Ruta("GET", "/api/admin/permisos", null, "admin.permisos"),
                new Ruta("PUT", "/api/admin/permisos", Map.of("matriz", Map.of()), "admin.permisos"),
                new Ruta("GET", "/api/admin/planes", null, "admin.planes"),
                new Ruta("PATCH", "/api/admin/planes/basico", Map.of(), "admin.planes"),
                new Ruta("GET", "/api/admin/eventos", null, "admin.eventos"));
    }

    private static MvcResult llamar(ClientePrueba nav, Ruta ruta) throws Exception {
        return switch (ruta.metodo()) {
            case "GET" -> nav.get(ruta.url());
            case "PATCH" -> nav.patch(ruta.url(), ruta.cuerpo());
            case "PUT" -> nav.put(ruta.url(), ruta.cuerpo());
            default -> throw new IllegalArgumentException(ruta.metodo());
        };
    }

    @Test
    void elAdminAccedeATodosLosEndpoints() throws Exception {
        Sesion admin = admin();
        Sesion otro = pendiente();
        for (Ruta ruta : rutas(otro.id())) {
            MvcResult r = llamar(admin.nav(), ruta);
            assertThat(estado(r)).as(ruta.metodo() + " " + ruta.url()).isEqualTo(200);
        }
    }

    @Test
    void sinSesionTodosDan401() throws Exception {
        ClientePrueba anonimo = cliente();
        for (Ruta ruta : rutas(1)) {
            MvcResult r = llamar(anonimo, ruta);
            assertThat(estado(r)).as(ruta.metodo() + " " + ruta.url()).isEqualTo(401);
            assertThat(cuerpo(r).get("error").asString()).isNotBlank();
        }
    }

    @Test
    void pendienteYBasicoDan403ConElPermisoFaltanteYEventoDeAcceso() throws Exception {
        Sesion objetivo = pendiente();
        for (Sesion s : List.of(pendiente(), basico())) {
            for (Ruta ruta : rutas(objetivo.id())) {
                int antes = eventos("acceso.denegado", s.id());
                MvcResult r = llamar(s.nav(), ruta);
                assertThat(estado(r)).as(ruta.metodo() + " " + ruta.url()).isEqualTo(403);
                JsonNode json = cuerpo(r);
                assertThat(ClientePrueba.textos(json.get("permisos_faltantes"))).containsExactly(ruta.permiso());
                assertThat(eventos("acceso.denegado", s.id())).isEqualTo(antes + 1);
            }
        }
        // El usuario objetivo no cambió por los intentos.
        assertThat(jdbc.queryForObject("SELECT estado FROM usuario WHERE id = ?", String.class, objetivo.id()))
                .isEqualTo("activo");
    }

    @Test
    void lasEscriturasSinCsrfDan403() throws Exception {
        Sesion admin = admin();
        Sesion objetivo = pendiente();
        MvcResult a = admin.nav().patchSinCsrf("/api/admin/usuarios/" + objetivo.id(), Map.of("estado", "suspendido"));
        MvcResult b = admin.nav().putSinCsrf("/api/admin/permisos", Map.of("matriz", Map.of("basico", List.of())));
        MvcResult c = admin.nav().patchSinCsrf("/api/admin/planes/basico", Map.of("precio_cop", 1));
        for (MvcResult r : List.of(a, b, c)) {
            assertThat(estado(r)).isEqualTo(403);
            assertThat(cuerpo(r).get("error").asString()).isNotBlank();
        }
        assertThat(jdbc.queryForObject("SELECT estado FROM usuario WHERE id = ?", String.class, objetivo.id()))
                .isEqualTo("activo");
        assertThat(jdbc.queryForObject("SELECT precio_cop FROM plan WHERE codigo = 'basico'", Long.class))
                .isEqualTo(20000L);
        assertThat(matrizEnBase()).hasSize(20);
    }

    @Test
    void lasFormasJsonSonLasDelContrato() throws Exception {
        Sesion admin = admin();
        basico();

        JsonNode resumen = cuerpo(admin.nav().get("/api/admin/resumen"));
        assertThat(claves(resumen)).containsExactly("usuarios", "suscritos", "ingresos_cop", "consultas", "alertas_24h");
        resumen.properties().forEach(e -> assertThat(e.getValue().isIntegralNumber()).isTrue());

        JsonNode usuarios = cuerpo(admin.nav().get("/api/admin/usuarios"));
        assertThat(claves(usuarios)).containsExactly("usuarios");
        assertThat(claves(usuarios.get("usuarios").get(0)))
                .containsExactly("id", "nombre", "email", "institucion", "rol", "estado", "suscripcion_fin");

        JsonNode permisos = cuerpo(admin.nav().get("/api/admin/permisos"));
        assertThat(claves(permisos)).containsExactly("roles", "permisos", "matriz");
        assertThat(claves(permisos.get("matriz"))).containsExactly("pendiente", "basico", "avanzado", "admin");
        assertThat(permisos.get("permisos").isObject()).isTrue();

        JsonNode planes = cuerpo(admin.nav().get("/api/admin/planes"));
        assertThat(claves(planes)).containsExactly("planes");
        assertThat(claves(planes.get("planes").get(0)))
                .containsExactly("codigo", "nombre", "descripcion", "precio_cop", "activo");

        JsonNode eventos = cuerpo(admin.nav().get("/api/admin/eventos"));
        assertThat(claves(eventos)).containsExactly("eventos");
        assertThat(eventos.get("eventos").size()).isGreaterThan(0);
        assertThat(claves(eventos.get("eventos").get(0)))
                .containsExactly("creado", "tipo", "usuario_id", "email", "ip", "detalle");
    }

    @Test
    void ningunaRespuestaTrae_hashes_llaves_ni_titulos() throws Exception {
        Sesion admin = admin();
        Sesion dueno = basico();
        String titulo = "Titulo-Reservado-QWERTY";
        assertThat(estado(dueno.nav().post("/api/casos", Map.of("texto", titulo)))).isEqualTo(201);
        String hash = jdbc.queryForObject("SELECT password_hash FROM usuario WHERE id = ?", String.class, dueno.id());

        StringBuilder todo = new StringBuilder();
        for (Ruta ruta : rutas(dueno.id())) {
            if (ruta.metodo().equals("GET")) {
                todo.append(ClientePrueba.texto(admin.nav().get(ruta.url())));
            }
        }
        // Un cambio de estado tampoco devuelve más que {ok:true}.
        MvcResult patch = admin.nav().patch("/api/admin/usuarios/" + dueno.id(), Map.of("estado", "suspendido"));
        assertThat(ClientePrueba.texto(patch)).isEqualTo("{\"ok\":true}");

        String texto = todo.toString();
        assertThat(texto).doesNotContain("password_hash", "\"dek", "\"titulo", "titulo_cifrado",
                titulo, hash, "$2a$", "$2b$");
    }

    @Test
    void elAdminNoVeCasosAjenosNiExisteEndpointParaRestablecerContrasenas() throws Exception {
        Sesion admin = admin();
        Sesion dueno = basico();
        MvcResult creado = dueno.nav().post("/api/casos", Map.of("texto", "Asunto privado del dueño"));
        long casoId = cuerpo(creado).get("caso_id").asLong();
        assertThat(estado(admin.nav().get("/api/casos/" + casoId))).isEqualTo(404);
        assertThat(ClientePrueba.json(admin.nav().get("/api/casos")).get("casos").size()).isZero();

        String hashAntes = jdbc.queryForObject("SELECT password_hash FROM usuario WHERE id = ?", String.class, dueno.id());
        long id = dueno.id();
        for (String ruta : List.of("/api/admin/usuarios/" + id + "/password", "/api/admin/usuarios/" + id + "/restablecer",
                "/api/admin/restablecer", "/api/admin/casos/" + casoId)) {
            int e = estado(admin.nav().post(ruta, Map.of("password", "Otra-Clave-2026")));
            assertThat(e).as(ruta).isIn(404, 405);
        }
        // Ni siquiera por el PATCH de estado se puede tocar la contraseña.
        MvcResult r = admin.nav().patch("/api/admin/usuarios/" + id, Map.of("password", "Otra-Clave-2026"));
        assertThat(estado(r)).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT password_hash FROM usuario WHERE id = ?", String.class, id))
                .isEqualTo(hashAntes);
    }
}
