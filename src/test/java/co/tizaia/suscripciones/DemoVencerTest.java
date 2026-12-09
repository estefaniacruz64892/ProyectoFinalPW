package co.tizaia.suscripciones;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Perfil demo con una clave válida: loopback + X-Demo-Clave, sin CSRF, sin tocar el estado. */
@ActiveProfiles("demo")
@TestPropertySource(properties = "tiza.demo.clave=clave-demo-de-prueba-1234")
class DemoVencerTest extends PruebaSuscripciones {

    private static final String CLAVE = "clave-demo-de-prueba-1234";
    private static final String RUTA = "/demo/vencer-suscripcion";

    private MockHttpServletRequestBuilder peticion(String correo, String clave, String origen) {
        MockHttpServletRequestBuilder b = post(RUTA).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + correo + "\"}")
                .with(r -> {
                    r.setRemoteAddr(origen);
                    return r;
                });
        if (clave != null) {
            b.header("X-Demo-Clave", clave);
        }
        return b;
    }

    private int estado(String correo, String clave, String origen) throws Exception {
        return mvc.perform(peticion(correo, clave, origen)).andReturn().getResponse().getStatus();
    }

    private long idDe(String correo) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, correo);
    }

    private Cuenta conPlan(ClientePrueba nav, Instant inicio, Instant vence) throws Exception {
        Cuenta cuenta = nav.registrar();
        insertar(idDe(cuenta.email()), "basico", inicio, vence, "ACTIVA");
        return cuenta;
    }

    @Test
    void conClaveCorrectaDesdeLoopbackVenceSinTocarElEstado() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = conPlan(nav, reloj.instant().minus(Duration.ofDays(3)),
                reloj.instant().plus(Duration.ofDays(27)));
        long id = idDe(cuenta.email());
        assertThat(ClientePrueba.json(nav.get("/api/auth/yo")).get("rol").asString()).isEqualTo("basico");

        // Sin token CSRF y con el correo en mayúsculas.
        MvcResult r = mvc.perform(peticion(cuenta.email().toUpperCase(), CLAVE, "127.0.0.1")).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("ok").asBoolean()).isTrue();

        Fila fila = filas(id).get(0);
        assertThat(fila.estado()).isEqualTo("ACTIVA");
        assertThat(fila.venceEn()).isEqualTo(reloj.instant());
        assertThat(fila.canceladaEn()).isNull();
        // El acceso se pierde por vence_en, sin que corra la tarea.
        assertThat(ClientePrueba.json(nav.get("/api/auth/yo")).get("rol").asString()).isEqualTo("pendiente");
        assertThat(detalles("suscripcion.vencida.demo", id)).hasSize(1);
        assertThat(detalles("suscripcion.vencida.demo", id).get(0)).doesNotContain(cuenta.email());
    }

    @Test
    void siElInicioNoEsAnteriorAAhoraLoAdelantaUnSegundo() throws Exception {
        Cuenta cuenta = conPlan(cliente(), reloj.instant(), reloj.instant().plus(Duration.ofDays(30)));
        long id = idDe(cuenta.email());

        assertThat(estado(cuenta.email(), CLAVE, "127.0.0.1")).isEqualTo(200);

        Fila fila = filas(id).get(0);
        assertThat(fila.venceEn()).isEqualTo(reloj.instant());
        assertThat(fila.inicio()).isEqualTo(reloj.instant().minusSeconds(1));
    }

    @Test
    void claveAusenteOErradaDa403SinEfecto() throws Exception {
        Cuenta cuenta = conPlan(cliente(), reloj.instant().minus(Duration.ofDays(1)),
                reloj.instant().plus(Duration.ofDays(29)));
        long id = idDe(cuenta.email());
        Instant antes = filas(id).get(0).venceEn();

        assertThat(estado(cuenta.email(), null, "127.0.0.1")).isEqualTo(403);
        assertThat(estado(cuenta.email(), "clave-demo-de-prueba-1235", "127.0.0.1")).isEqualTo(403);
        assertThat(estado(cuenta.email(), "", "127.0.0.1")).isEqualTo(403);
        assertThat(estado(cuenta.email(), CLAVE + "x", "127.0.0.1")).isEqualTo(403);
        assertThat(filas(id).get(0).venceEn()).isEqualTo(antes);
        assertThat(detalles("suscripcion.vencida.demo", id)).isEmpty();
    }

    @Test
    void siNoEsLoopbackResponde404AunConLaClaveCorrecta() throws Exception {
        Cuenta cuenta = conPlan(cliente(), reloj.instant().minus(Duration.ofDays(1)),
                reloj.instant().plus(Duration.ofDays(29)));
        long id = idDe(cuenta.email());
        Instant antes = filas(id).get(0).venceEn();

        assertThat(estado(cuenta.email(), CLAVE, "10.1.2.3")).isEqualTo(404);
        assertThat(estado(cuenta.email(), CLAVE, "192.168.0.5")).isEqualTo(404);
        assertThat(filas(id).get(0).venceEn()).isEqualTo(antes);
        // El loopback IPv6 sí pasa.
        assertThat(estado(cuenta.email(), CLAVE, "0:0:0:0:0:0:0:1")).isEqualTo(200);
    }

    @Test
    void usuarioInexistenteSinSuscripcionOCorreoVacio() throws Exception {
        assertThat(estado("nadie@colegio.edu.co", CLAVE, "127.0.0.1")).isEqualTo(404);
        Cuenta sinPlan = cliente().registrar();
        assertThat(estado(sinPlan.email(), CLAVE, "127.0.0.1")).isEqualTo(409);
        assertThat(estado("", CLAVE, "127.0.0.1")).isEqualTo(400);
    }

    @Test
    void comparacionDeClavesYLoopbackSonExactas() {
        assertThat(DemoControlador.iguales("abc", "abc")).isTrue();
        assertThat(DemoControlador.iguales("abc", "abd")).isFalse();
        assertThat(DemoControlador.iguales("abc", "abcd")).isFalse();
        assertThat(DemoControlador.esLoopback("127.0.0.1")).isTrue();
        assertThat(DemoControlador.esLoopback("::1")).isTrue();
        assertThat(DemoControlador.esLoopback("10.0.0.1")).isFalse();
        assertThat(DemoControlador.esLoopback(null)).isFalse();
    }
}
