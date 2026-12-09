package co.tizaia.admin;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Base de las pruebas de administración. Las pruebas comparten base: todo usuario que crean se
 * borra al terminar y la matriz de permisos y los planes vuelven a sus semillas.
 */
abstract class PruebaAdmin extends PruebaAcceso {

    private final List<Long> creados = new ArrayList<>();

    /** Cuenta con sesión abierta. */
    protected record Sesion(ClientePrueba nav, long id, String email) {
    }

    /** Usuario sin suscripción (rol efectivo pendiente). */
    protected Sesion pendiente() throws Exception {
        ClientePrueba nav = cliente();
        ClientePrueba.Cuenta cuenta = nav.registrar();
        long id = jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, cuenta.email());
        creados.add(id);
        return new Sesion(nav, id, cuenta.email());
    }

    protected Sesion basico() throws Exception {
        Sesion s = pendiente();
        suscribir(s.id(), "basico", reloj.instant().plus(Duration.ofDays(20)));
        return s;
    }

    protected Sesion admin() throws Exception {
        Sesion s = pendiente();
        jdbc.update("UPDATE usuario SET rol = 'admin' WHERE id = ?", s.id());
        return s;
    }

    protected void suscribir(long usuarioId, String plan, Instant vence) {
        suscribir(usuarioId, plan, reloj.instant().isBefore(vence) ? reloj.instant() : vence.minus(Duration.ofDays(30)), vence);
    }

    protected void suscribir(long usuarioId, String plan, Instant inicio, Instant vence) {
        jdbc.update("INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado) "
                + "VALUES (?, ?, ?, ?, 'ACTIVA')", usuarioId, plan, Timestamp.from(inicio),
                Timestamp.from(vence));
    }

    protected static JsonNode cuerpo(MvcResult r) {
        return ClientePrueba.json(r);
    }

    protected static int estado(MvcResult r) {
        return r.getResponse().getStatus();
    }

    protected static List<String> claves(JsonNode nodo) {
        List<String> claves = new ArrayList<>();
        nodo.properties().forEach(e -> claves.add(e.getKey()));
        return claves;
    }

    protected int eventos(String tipo, long usuarioId) {
        return jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = ? AND usuario_id = ?",
                Integer.class, tipo, usuarioId);
    }

    protected List<Map<String, Object>> matrizEnBase() {
        return jdbc.queryForList("SELECT rol, permiso FROM rol_permiso ORDER BY rol, permiso");
    }

    @AfterEach
    void limpiarYRestaurar() {
        for (long id : creados) {
            jdbc.update("DELETE FROM evento_pago WHERE pago_id IN (SELECT id FROM pago WHERE usuario_id = ?)", id);
            jdbc.update("DELETE FROM pago WHERE usuario_id = ?", id);
            jdbc.update("DELETE FROM caso WHERE usuario_id = ?", id);
            jdbc.update("DELETE FROM suscripcion WHERE usuario_id = ?", id);
            jdbc.update("DELETE FROM llave_usuario WHERE usuario_id = ?", id);
            jdbc.update("DELETE FROM usuario WHERE id = ?", id);
        }
        creados.clear();
        restaurarMatriz();
        jdbc.update("UPDATE plan SET nombre = 'Plan Básico', descripcion = 'Consultas jurídicas con historial cifrado.', "
                + "precio_cop = 20000, activo = true WHERE codigo = 'basico'");
        jdbc.update("UPDATE plan SET nombre = 'Plan Avanzado', "
                + "descripcion = 'Mismas funciones del Plan Básico en esta entrega.', "
                + "precio_cop = 100000, activo = true WHERE codigo = 'avanzado'");
    }

    /** La matriz sembrada por V1 (contrato técnico, sección 3). */
    protected void restaurarMatriz() {
        jdbc.update("DELETE FROM rol_permiso");
        for (String rol : List.of("pendiente", "basico", "avanzado", "admin")) {
            for (String p : List.of("cuenta.ver", "pago.realizar", "historial.ver")) {
                jdbc.update("INSERT INTO rol_permiso (rol, permiso) VALUES (?, ?)", rol, p);
            }
        }
        for (String rol : List.of("basico", "avanzado", "admin")) {
            jdbc.update("INSERT INTO rol_permiso (rol, permiso) VALUES (?, 'consulta.crear')", rol);
        }
        for (String p : List.of("admin.resumen", "admin.usuarios", "admin.permisos", "admin.planes", "admin.eventos")) {
            jdbc.update("INSERT INTO rol_permiso (rol, permiso) VALUES ('admin', ?)", p);
        }
    }
}
