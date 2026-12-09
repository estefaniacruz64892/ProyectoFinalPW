package co.tizaia.suscripciones;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import co.tizaia.soporte.ClientePrueba.Cuenta;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** Perfil demo con la clave del servidor corta: el endpoint responde 404 aunque la cabecera coincida. */
@ActiveProfiles("demo")
@TestPropertySource(properties = "tiza.demo.clave=corta-15-chars!")
class DemoClaveInvalidaTest extends PruebaSuscripciones {

    @Test
    void claveCortaEnElServidorDa404YNoVenceNada() throws Exception {
        assertThat("corta-15-chars!").hasSize(15);
        Cuenta cuenta = cliente().registrar();
        long id = jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, cuenta.email());
        insertar(id, "basico", reloj.instant().minus(Duration.ofDays(1)), reloj.instant().plus(Duration.ofDays(29)),
                "ACTIVA");
        Instant antes = filas(id).get(0).venceEn();

        for (String clave : new String[] {"corta-15-chars!", "", "otra"}) {
            int estado = mvc.perform(post("/demo/vencer-suscripcion").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + cuenta.email() + "\"}").header("X-Demo-Clave", clave))
                    .andReturn().getResponse().getStatus();
            assertThat(estado).isEqualTo(404);
        }
        assertThat(filas(id).get(0).venceEn()).isEqualTo(antes);
    }

    @Test
    void validaElLargoMinimoDeLaClave() {
        assertThat(new PropiedadesDemo(null).claveValida()).isFalse();
        assertThat(new PropiedadesDemo("").claveValida()).isFalse();
        assertThat(new PropiedadesDemo("a".repeat(15)).claveValida()).isFalse();
        assertThat(new PropiedadesDemo("a".repeat(16)).claveValida()).isTrue();
        assertThat(new PropiedadesDemo("a".repeat(16)).toString()).doesNotContain("aaaa");
    }
}
