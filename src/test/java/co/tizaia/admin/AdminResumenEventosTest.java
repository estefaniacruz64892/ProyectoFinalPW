package co.tizaia.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Resumen (con el reloj) y registro de eventos. */
class AdminResumenEventosTest extends PruebaAdmin {

    private static final String MARCA = "prueba-admin-eventos";

    @AfterEach
    void borrarEventosDePrueba() {
        jdbc.update("DELETE FROM evento WHERE detalle LIKE ?", MARCA + "%");
        jdbc.update("DELETE FROM evento WHERE tipo = 'prueba.eventos'");
    }

    private void evento(String tipo, Instant creado, String detalle) {
        jdbc.update("INSERT INTO evento (usuario_id, tipo, email, ip, detalle, creado) VALUES (NULL, ?, NULL, NULL, ?, ?)",
                tipo, detalle, Timestamp.from(creado));
    }

    private JsonNode resumen(Sesion admin) throws Exception {
        return cuerpo(admin.nav().get("/api/admin/resumen"));
    }

    @Test
    void elResumenCuentaUsuariosSuscritosIngresosConsultasYAlertas() throws Exception {
        Sesion admin = admin();
        JsonNode antes = resumen(admin);

        Sesion suscrito = basico();
        Sesion pendiente = pendiente();
        // Vencida y cancelada: no son suscritos.
        suscribir(pendiente.id(), "basico", reloj.instant().minusSeconds(1));
        assertThat(estado(suscrito.nav().post("/api/casos", Map.of("texto", "Una consulta")))).isEqualTo(201);
        assertThat(estado(suscrito.nav().post("/api/casos", Map.of("texto", "Otra consulta")))).isEqualTo(201);
        insertarPago(suscrito.id(), 2_000_000L, "aprobado");
        insertarPago(suscrito.id(), 10_000_000L, "aprobado");
        insertarPago(suscrito.id(), 5_000_000L, "pendiente");
        insertarPago(suscrito.id(), 7_000_000L, "rechazado");
        Instant ahora = reloj.instant();
        evento("login.fallido", ahora.minus(Duration.ofHours(23)), MARCA);
        evento("login.bloqueado", ahora, MARCA);
        evento("acceso.denegado", ahora.minus(Duration.ofHours(24)).minusSeconds(1), MARCA);
        evento("webhook.rechazado", ahora.minus(Duration.ofHours(25)), MARCA);
        evento("login.ok", ahora, MARCA);
        evento("logout", ahora, MARCA);

        JsonNode despues = resumen(admin);

        assertThat(despues.get("usuarios").asLong() - antes.get("usuarios").asLong()).isEqualTo(2);
        assertThat(despues.get("suscritos").asLong() - antes.get("suscritos").asLong()).isEqualTo(1);
        assertThat(despues.get("ingresos_cop").asLong() - antes.get("ingresos_cop").asLong()).isEqualTo(120_000);
        assertThat(despues.get("consultas").asLong() - antes.get("consultas").asLong()).isEqualTo(2);
        assertThat(despues.get("alertas_24h").asLong() - antes.get("alertas_24h").asLong()).isEqualTo(2);
    }

    @Test
    void lasAlertasYLosSuscritosSiguenAlRelojDePrueba() throws Exception {
        Sesion admin = admin();
        Sesion suscrito = pendiente();
        suscribir(suscrito.id(), "basico", reloj.instant().plus(Duration.ofHours(3)));
        Instant inicio = reloj.instant();
        // Dentro de las 8 h de la sesión del admin.
        evento("login.fallido", inicio.minus(Duration.ofHours(23)), MARCA);
        evento("login.bloqueado", inicio, MARCA);
        JsonNode antes = resumen(admin);

        reloj.avanzar(Duration.ofHours(2));
        JsonNode dosHoras = resumen(admin);
        // El de hace 23 h ya pasó de las 24 h; el de "hace 2 h" sigue dentro. Y la suscripción vive aún.
        assertThat(antes.get("alertas_24h").asLong() - dosHoras.get("alertas_24h").asLong()).isEqualTo(1);
        assertThat(suscripcionFin(admin, suscrito.email())).isNotNull();

        reloj.avanzar(Duration.ofHours(2));
        JsonNode cuatroHoras = resumen(admin);
        // La suscripción venció a las 3 h: deja de contarse como suscrita.
        assertThat(dosHoras.get("suscritos").asLong()).isGreaterThan(cuatroHoras.get("suscritos").asLong());
        assertThat(suscripcionFin(admin, suscrito.email())).isNull();
    }

    @Test
    void losEventosSonLosUltimos200PorFechaYLuegoIdDescendente() throws Exception {
        Sesion admin = admin();
        Instant base = reloj.instant().plus(Duration.ofDays(3650));
        for (int i = 0; i < 205; i++) {
            evento("prueba.eventos", base.plusSeconds(i), "n=" + i);
        }
        // Empate de fecha: gana el id mayor.
        evento("prueba.eventos", base.plusSeconds(1000), "n=empate-a");
        evento("prueba.eventos", base.plusSeconds(1000), "n=empate-b");

        JsonNode eventos = cuerpo(admin.nav().get("/api/admin/eventos")).get("eventos");

        assertThat(eventos.size()).isEqualTo(200);
        List<String> detalles = new ArrayList<>();
        eventos.forEach(e -> detalles.add(e.get("detalle").asString()));
        assertThat(detalles.subList(0, 4)).containsExactly("n=empate-b", "n=empate-a", "n=204", "n=203");
        assertThat(detalles.get(199)).isEqualTo("n=7");
        JsonNode primero = eventos.get(0);
        assertThat(primero.get("tipo").asString()).isEqualTo("prueba.eventos");
        assertThat(primero.get("usuario_id").isNull()).isTrue();
        assertThat(primero.get("email").isNull()).isTrue();
        assertThat(primero.get("ip").isNull()).isTrue();
        assertThat(Instant.parse(primero.get("creado").asString())).isEqualTo(base.plusSeconds(1000));
    }

    /** Fin de la suscripción vigente del usuario según el listado de administración; {@code null} si no hay. */
    private Instant suscripcionFin(Sesion admin, String email) throws Exception {
        for (JsonNode u : cuerpo(admin.nav().get("/api/admin/usuarios")).get("usuarios")) {
            if (u.get("email").asString().equals(email)) {
                return u.get("suscripcion_fin").isNull() ? null : Instant.parse(u.get("suscripcion_fin").asString());
            }
        }
        throw new AssertionError("No aparece " + email);
    }

    private void insertarPago(long usuarioId, long centavos, String estado) {
        jdbc.update("INSERT INTO pago (usuario_id, plan_codigo, referencia, monto_centavos, moneda, estado, creado, actualizado) "
                + "VALUES (?, 'basico', ?, ?, 'COP', ?, ?, ?)", usuarioId,
                "TZ-" + java.util.UUID.randomUUID().toString().replace("-", ""), centavos, estado,
                Timestamp.from(reloj.instant()), Timestamp.from(reloj.instant()));
    }
}
