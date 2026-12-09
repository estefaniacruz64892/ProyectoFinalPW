package co.tizaia.suscripciones;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** Sin el perfil demo el endpoint no existe: ni controlador ni servicio, y no hay efecto. */
class DemoAusenteSinPerfilTest extends PruebaSuscripciones {

    @Autowired
    private ApplicationContext contexto;

    @Test
    void noExistenLosBeansDeDemo() {
        assertThat(contexto.getBeanNamesForType(DemoControlador.class)).isEmpty();
        assertThat(contexto.getBeanNamesForType(ServicioDemoSuscripcion.class)).isEmpty();
    }

    @Test
    void laPeticionNoTieneEfecto() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        long id = jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, cuenta.email());
        insertar(id, "basico", reloj.instant().minus(Duration.ofDays(1)), reloj.instant().plus(Duration.ofDays(29)),
                "ACTIVA");
        Instant antes = filas(id).get(0).venceEn();

        // Con token CSRF válido (llega al enrutador) y sin él (lo frena CSRF): nunca hay efecto.
        int conCsrf = nav.post("/demo/vencer-suscripcion", Map.of("email", cuenta.email()))
                .getResponse().getStatus();
        int sinCsrf = cliente().postSinCsrf("/demo/vencer-suscripcion", Map.of("email", cuenta.email()))
                .getResponse().getStatus();

        assertThat(conCsrf).isIn(401, 404);
        assertThat(sinCsrf).isIn(401, 403, 404);
        assertThat(filas(id).get(0).venceEn()).isEqualTo(antes);
        assertThat(detalles("suscripcion.vencida.demo", id)).isEmpty();
    }
}
