package co.tizaia.admin;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.usuarios.Autenticar;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Listado de usuarios y suspensión/reactivación. */
class AdminUsuariosTest extends PruebaAdmin {

    private static JsonNode fila(JsonNode usuarios, String email) {
        for (JsonNode u : usuarios.get("usuarios")) {
            if (u.get("email").asString().equals(email)) {
                return u;
            }
        }
        throw new AssertionError("No aparece " + email);
    }

    private int version(long id) {
        return jdbc.queryForObject("SELECT version_seguridad FROM usuario WHERE id = ?", Integer.class, id);
    }

    private String estadoEnBase(long id) {
        return jdbc.queryForObject("SELECT estado FROM usuario WHERE id = ?", String.class, id);
    }

    @Test
    void elListadoTraeRolEfectivoYFinDeLaSuscripcionVigente() throws Exception {
        Sesion admin = admin();
        Sesion pendiente = pendiente();
        Sesion basico = basico();
        Sesion avanzado = pendiente();
        Instant vence = reloj.instant().plus(Duration.ofDays(10));
        suscribir(avanzado.id(), "avanzado", vence);
        // Vencida (aunque su fila siga ACTIVA) y cancelada: no cuentan.
        Sesion vencida = pendiente();
        suscribir(vencida.id(), "basico", reloj.instant().minusSeconds(1));
        Sesion cancelada = pendiente();
        suscribir(cancelada.id(), "basico", reloj.instant().plus(Duration.ofDays(3)));
        jdbc.update("UPDATE suscripcion SET estado = 'CANCELADA', cancelada_en = ? WHERE usuario_id = ?",
                Timestamp.from(reloj.instant()), cancelada.id());

        JsonNode usuarios = cuerpo(admin.nav().get("/api/admin/usuarios"));

        assertThat(usuarios.get("usuarios").size()).isLessThanOrEqualTo(500);
        assertThat(fila(usuarios, admin.email()).get("rol").asString()).isEqualTo("admin");
        assertThat(fila(usuarios, admin.email()).get("suscripcion_fin").isNull()).isTrue();
        assertThat(fila(usuarios, pendiente.email()).get("rol").asString()).isEqualTo("pendiente");
        assertThat(fila(usuarios, pendiente.email()).get("estado").asString()).isEqualTo("activo");
        assertThat(fila(usuarios, pendiente.email()).get("suscripcion_fin").isNull()).isTrue();
        assertThat(fila(usuarios, basico.email()).get("rol").asString()).isEqualTo("basico");
        assertThat(Instant.parse(fila(usuarios, basico.email()).get("suscripcion_fin").asString()))
                .isEqualTo(reloj.instant().plus(Duration.ofDays(20)));
        JsonNode filaAvanzado = fila(usuarios, avanzado.email());
        assertThat(filaAvanzado.get("rol").asString()).isEqualTo("avanzado");
        assertThat(Instant.parse(filaAvanzado.get("suscripcion_fin").asString())).isEqualTo(vence);
        assertThat(fila(usuarios, vencida.email()).get("rol").asString()).isEqualTo("pendiente");
        assertThat(fila(usuarios, vencida.email()).get("suscripcion_fin").isNull()).isTrue();
        assertThat(fila(usuarios, cancelada.email()).get("rol").asString()).isEqualTo("pendiente");
        assertThat(fila(usuarios, cancelada.email()).get("suscripcion_fin").isNull()).isTrue();
        assertThat(fila(usuarios, pendiente.email()).get("institucion").asString()).isEqualTo("Colegio San José");
    }

    @Test
    void elListadoVaDelMasNuevoAlMasViejoYTopa500() throws Exception {
        Sesion admin = admin();
        Sesion primero = pendiente();
        Sesion segundo = pendiente();
        Sesion tercero = pendiente();
        // El más reciente por fecha de creación va primero, sin importar el id.
        jdbc.update("UPDATE usuario SET creado = ? WHERE id = ?", Timestamp.from(reloj.instant().plusSeconds(60)), primero.id());
        JsonNode lista = cuerpo(admin.nav().get("/api/admin/usuarios")).get("usuarios");
        java.util.List<String> correos = new java.util.ArrayList<>();
        lista.forEach(u -> correos.add(u.get("email").asString()));
        assertThat(correos.indexOf(primero.email())).isLessThan(correos.indexOf(tercero.email()));
        assertThat(correos.indexOf(tercero.email())).isLessThan(correos.indexOf(segundo.email()));
        assertThat(lista.size()).isLessThanOrEqualTo(500);
    }

    @Test
    void suspenderCierraLaSesionAlInstanteYReactivarPermiteEntrarYLeerElHistorial() throws Exception {
        Sesion admin = admin();
        Sesion usuario = basico();
        long casoId = cuerpo(usuario.nav().post("/api/casos", Map.of("texto", "Consulta previa a la suspensión")))
                .get("caso_id").asLong();
        LlaveAbierta llave = (LlaveAbierta) usuario.nav().sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);
        assertThat(llave.estaAbierta()).isTrue();
        int version = version(usuario.id());

        MvcResult r = admin.nav().patch("/api/admin/usuarios/" + usuario.id(), Map.of("estado", "suspendido"));

        assertThat(estado(r)).isEqualTo(200);
        assertThat(ClientePrueba.texto(r)).isEqualTo("{\"ok\":true}");
        assertThat(estadoEnBase(usuario.id())).isEqualTo("suspendido");
        assertThat(version(usuario.id())).isEqualTo(version + 1);
        // La llave se cerró en el acto y la siguiente petición de su sesión es anónima.
        assertThat(llave.estaAbierta()).isFalse();
        assertThat(estado(usuario.nav().get("/api/auth/yo"))).isEqualTo(401);
        // Suspendido vuelve a entrar, lee su historial pero no consulta.
        ClientePrueba intento = cliente();
        assertThat(estado(intento.login(usuario.email(), ClientePrueba.CLAVE))).isEqualTo(200);
        assertThat(estado(intento.get("/api/casos/" + casoId))).isEqualTo(200);
        assertThat(estado(intento.post("/api/casos", Map.of("texto", "Otra consulta")))).isEqualTo(403);
        assertThat(estado(intento.post("/api/casos/" + casoId + "/mensajes", Map.of("texto", "Sigo")))).isEqualTo(403);
        // Evento tras el commit, a nombre del admin.
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'usuario.estado' AND usuario_id = ?",
                String.class, admin.id())).isEqualTo("usuario=" + usuario.id() + " estado=suspendido");
        assertThat(jdbc.queryForObject("SELECT email FROM evento WHERE tipo = 'usuario.estado' AND usuario_id = ?",
                String.class, admin.id())).isEqualTo(admin.email());
        assertThat(cuerpo(admin.nav().get("/api/admin/usuarios")).get("usuarios").toString())
                .contains("\"estado\":\"suspendido\"");

        // Reactivar: entra de nuevo y su historial sigue legible.
        MvcResult reactivar = admin.nav().patch("/api/admin/usuarios/" + usuario.id(), Map.of("estado", "activo"));
        assertThat(estado(reactivar)).isEqualTo(200);
        assertThat(version(usuario.id())).isEqualTo(version + 2);
        ClientePrueba nuevo = cliente();
        assertThat(estado(nuevo.login(usuario.email(), ClientePrueba.CLAVE))).isEqualTo(200);
        JsonNode caso = cuerpo(nuevo.get("/api/casos/" + casoId));
        assertThat(caso.get("mensajes").get(0).get("texto").asString()).isEqualTo("Consulta previa a la suspensión");
        assertThat(cuerpo(nuevo.get("/api/casos")).get("casos").size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'usuario.estado' AND usuario_id = ?",
                Integer.class, admin.id())).isEqualTo(2);
    }

    @Test
    void suspenderCierraTodasLasSesionesDelUsuario() throws Exception {
        Sesion admin = admin();
        Sesion usuario = basico();
        ClientePrueba otroNavegador = cliente();
        assertThat(estado(otroNavegador.login(usuario.email(), ClientePrueba.CLAVE))).isEqualTo(200);
        LlaveAbierta llaveB = (LlaveAbierta) otroNavegador.sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);

        admin.nav().patch("/api/admin/usuarios/" + usuario.id(), Map.of("estado", "suspendido"));

        assertThat(llaveB.estaAbierta()).isFalse();
        assertThat(estado(otroNavegador.get("/api/auth/yo"))).isEqualTo(401);
        assertThat(estado(usuario.nav().get("/api/auth/yo"))).isEqualTo(401);
    }

    @Test
    void sinCambioNoHayEfectoNiEvento() throws Exception {
        Sesion admin = admin();
        Sesion usuario = basico();
        int version = version(usuario.id());
        int eventos = eventos("usuario.estado", admin.id());

        MvcResult r = admin.nav().patch("/api/admin/usuarios/" + usuario.id(), Map.of("estado", "activo"));

        assertThat(estado(r)).isEqualTo(200);
        assertThat(version(usuario.id())).isEqualTo(version);
        assertThat(eventos("usuario.estado", admin.id())).isEqualTo(eventos);
        // Su sesión sigue viva.
        assertThat(estado(usuario.nav().get("/api/auth/yo"))).isEqualTo(200);
    }

    @Test
    void noSePuedeSuspenderASiMismoNiAOtroAdmin() throws Exception {
        Sesion admin = admin();
        Sesion otroAdmin = admin();
        int eventos = eventos("usuario.estado", admin.id());

        MvcResult propio = admin.nav().patch("/api/admin/usuarios/" + admin.id(), Map.of("estado", "suspendido"));
        assertThat(estado(propio)).isEqualTo(409);
        assertThat(cuerpo(propio).get("error").asString()).isEqualTo("No puedes suspender tu propia cuenta.");

        MvcResult ajeno = admin.nav().patch("/api/admin/usuarios/" + otroAdmin.id(), Map.of("estado", "suspendido"));
        assertThat(estado(ajeno)).isEqualTo(409);

        assertThat(estadoEnBase(admin.id())).isEqualTo("activo");
        assertThat(estadoEnBase(otroAdmin.id())).isEqualTo("activo");
        assertThat(eventos("usuario.estado", admin.id())).isEqualTo(eventos);
        assertThat(estado(admin.nav().get("/api/auth/yo"))).isEqualTo(200);
        assertThat(estado(otroAdmin.nav().get("/api/auth/yo"))).isEqualTo(200);
    }

    @Test
    void usuarioInexistenteDa404() throws Exception {
        Sesion admin = admin();
        MvcResult r = admin.nav().patch("/api/admin/usuarios/987654321", Map.of("estado", "suspendido"));
        assertThat(estado(r)).isEqualTo(404);
        assertThat(cuerpo(r).get("error").asString()).isNotBlank();
    }

    @Test
    void soloSeAdmiteEstadoYConValorValido() throws Exception {
        Sesion admin = admin();
        Sesion usuario = basico();
        String url = "/api/admin/usuarios/" + usuario.id();
        for (Object cuerpo : new Object[] {Map.of(), Map.of("estado", "borrado"), Map.of("estado", 1),
                "{\"estado\":null}", Map.of("estado", "activo", "rol", "admin"), Map.of("rol", "admin"),
                "[]", "{"}) {
            MvcResult r = admin.nav().patch(url, cuerpo);
            assertThat(estado(r)).as(String.valueOf(cuerpo)).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT rol FROM usuario WHERE id = ?", String.class, usuario.id()))
                .isEqualTo("usuario");
        assertThat(estadoEnBase(usuario.id())).isEqualTo("activo");
    }
}
