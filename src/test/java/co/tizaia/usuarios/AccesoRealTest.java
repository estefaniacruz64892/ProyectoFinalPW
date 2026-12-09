package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaIntegracion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Flujo completo con los beans REALES (BCrypt 12 y PBKDF2 de 600.000 iteraciones). No importa
 * {@code CriptoRapida}: comprueba que en produccion no se reduce el costo.
 */
class AccesoRealTest extends PruebaIntegracion {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private ServicioLlaves llaves;

    @Test
    void registroLoginYLogoutConElCostoDeProduccion() throws Exception {
        ClientePrueba nav = new ClientePrueba(mvc);
        String email = ClientePrueba.emailUnico();

        nav.registrar(email, ClientePrueba.CLAVE);

        String hash = jdbc.queryForObject("SELECT password_hash FROM usuario WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("$2a$12$");
        assertThat(encoder.matches(ClientePrueba.CLAVE, hash)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT iteraciones FROM llave_usuario WHERE usuario_id = (SELECT id FROM usuario WHERE email = ?)
                """, Integer.class, email)).isEqualTo(ServicioLlaves.ITERACIONES_PASSWORD).isEqualTo(600_000);

        ClientePrueba otro = new ClientePrueba(mvc);
        assertThat(otro.login(email, "Otra-Clave-9999").getResponse().getStatus()).isEqualTo(401);
        var ok = otro.login(email, ClientePrueba.CLAVE);
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(ok).get("siguiente").asString()).isEqualTo("/planes");
        assertThat(ClientePrueba.json(otro.get("/api/auth/yo")).get("email").asString()).isEqualTo(email);
        assertThat(otro.logout().getResponse().getStatus()).isEqualTo(200);
        assertThat(otro.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void recuperarYCambiarContrasenaConElCostoDeProduccion() throws Exception {
        ClientePrueba nav = new ClientePrueba(mvc);
        String email = ClientePrueba.emailUnico();
        var cuenta = nav.registrar(email, ClientePrueba.CLAVE);

        var r = new ClientePrueba(mvc).post("/api/auth/recuperar", java.util.Map.of("email", email,
                "codigo", cuenta.codigo(), "password", "Nueva-Clave-2027", "password_confirmacion", "Nueva-Clave-2027"));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);

        ClientePrueba otro = new ClientePrueba(mvc);
        assertThat(otro.login(email, "Nueva-Clave-2027").getResponse().getStatus()).isEqualTo(200);
        assertThat(otro.post("/api/auth/password", java.util.Map.of("actual", "Nueva-Clave-2027",
                "nueva", "Tercera-Clave-2028", "confirmacion", "Tercera-Clave-2028")).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(new ClientePrueba(mvc).login(email, "Tercera-Clave-2028").getResponse().getStatus()).isEqualTo(200);
    }
}
