package co.tizaia.suscripciones;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Con la tarea apagada, {@code vence_en} decide solo: un microsegundo antes sigue vigente; en el
 * instante exacto y despues, no. Afecta el rol, los permisos, {@code /api/auth/yo} y el 402.
 */
class VigenciaLimitesTest extends PruebaSuscripciones {

    private ClientePrueba nav;
    private long usuarioId;
    private Instant vence;

    private void preparar() throws Exception {
        nav = cliente();
        Cuenta cuenta = nav.registrar();
        usuarioId = jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, cuenta.email());
        vence = reloj.instant().plus(Duration.ofHours(1));
        insertar(usuarioId, "basico", reloj.instant(), vence, "ACTIVA");
    }

    private JsonNode yo() throws Exception {
        MvcResult r = nav.get("/api/auth/yo");
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return ClientePrueba.json(r);
    }

    @Test
    void unMicrosegundoAntesDeVencerSigueVigente() throws Exception {
        preparar();
        reloj.fijar(vence.minus(Duration.ofNanos(1_000)));

        JsonNode yo = yo();
        assertThat(yo.get("rol").asString()).isEqualTo("basico");
        assertThat(ClientePrueba.textos(yo.get("permisos"))).contains("consulta.crear");
        assertThat(yo.get("suscripcion").isNull()).isFalse();
        assertThat(nav.post("/api/casos", Map.of("texto", "Consulta de prueba")).getResponse().getStatus())
                .isEqualTo(201);
        assertThat(filas(usuarioId).get(0).estado()).isEqualTo("ACTIVA");
    }

    @Test
    void enElInstanteExactoYaNoEstaVigente() throws Exception {
        preparar();
        reloj.fijar(vence);
        verificarSinPlan();
    }

    @Test
    void unMicrosegundoDespuesNoEstaVigente() throws Exception {
        preparar();
        reloj.fijar(vence.plus(Duration.ofNanos(1_000)));
        verificarSinPlan();
    }

    private void verificarSinPlan() throws Exception {
        JsonNode yo = yo();
        assertThat(yo.get("rol").asString()).isEqualTo("pendiente");
        assertThat(ClientePrueba.textos(yo.get("permisos"))).doesNotContain("consulta.crear");
        assertThat(yo.get("suscripcion").isNull()).isTrue();
        assertThat(nav.post("/api/casos", Map.of("texto", "Consulta de prueba")).getResponse().getStatus())
                .isEqualTo(402);
        // El estado sigue ACTIVA: lo decide vence_en, no la tarea.
        assertThat(filas(usuarioId).get(0).estado()).isEqualTo("ACTIVA");
    }
}
