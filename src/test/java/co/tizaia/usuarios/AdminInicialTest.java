package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.config.PropiedadesTiza;
import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Administrador inicial. Usa su propio {@link AdminInicial} con propiedades propias (no las del
 * contexto, que van vacias) sobre los servicios reales del contexto.
 */
@ExtendWith(OutputCaptureExtension.class)
class AdminInicialTest extends PruebaAcceso {

    private static final String CLAVE_ADMIN = "Clave-Admin-2026";

    @Autowired
    private RepositorioUsuarios usuarios;

    @Autowired
    private ServicioCuentas cuentas;

    @Autowired
    private ServicioLlaves llaves;

    @Autowired
    private RepositorioLlaves repositorioLlaves;

    /** El contrato dice "si no existe ningun admin": otras pruebas comparten la base, asi que se parte de cero. */
    @BeforeEach
    void sinAdmins() {
        jdbc.update("DELETE FROM suscripcion WHERE usuario_id IN (SELECT id FROM usuario WHERE rol = 'admin')");
        jdbc.update("DELETE FROM llave_usuario WHERE usuario_id IN (SELECT id FROM usuario WHERE rol = 'admin')");
        jdbc.update("DELETE FROM usuario WHERE rol = 'admin'");
    }

    private AdminInicial con(String email, String password) {
        PropiedadesTiza propiedades = new PropiedadesTiza(new PropiedadesTiza.Admin(email, password),
                new PropiedadesTiza.Wompi(null, null, null, null), "http://localhost:8080", null,
                new PropiedadesTiza.Correo(null, false), new PropiedadesTiza.Respaldo(null),
                new PropiedadesTiza.Gemini(null, "m", "https://x.test", 30, 2048, 0.3));
        return new AdminInicial(propiedades, usuarios, cuentas);
    }

    @Test
    void creaAlAdminConDekYSinCodigoYPuedeEntrar() throws Exception {
        String email = ClientePrueba.emailUnico();

        assertThat(con(email.toUpperCase(), CLAVE_ADMIN).crearSiHaceFalta()).isTrue();

        Map<String, Object> fila = jdbc.queryForMap("SELECT * FROM usuario WHERE email = ?", email);
        assertThat(fila.get("rol")).isEqualTo("admin");
        assertThat(fila.get("nombre")).isEqualTo("Administración");
        assertThat(fila.get("institucion")).isEqualTo("Tiza IA");
        assertThat(fila.get("cargo")).isEqualTo("Administración");
        assertThat(fila.get("estado")).isEqualTo("activo");
        assertThat((String) fila.get("password_hash")).startsWith("$2");
        long id = ((Number) fila.get("id")).longValue();
        LlaveUsuario llave = repositorioLlaves.findById(id).orElseThrow();
        assertThat(llave.sobreCodigo()).isEmpty();
        try (LlaveAbierta dek = llaves.abrirConPassword(llave.sobrePassword(), CLAVE_ADMIN.toCharArray(), id)) {
            assertThat(dek.estaAbierta()).isTrue();
        }
        ClientePrueba nav = cliente();
        var r = nav.login(email, CLAVE_ADMIN);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("siguiente").asString()).isEqualTo("/admin");
        assertThat(ClientePrueba.json(nav.get("/api/auth/yo")).get("rol").asString()).isEqualTo("admin");
    }

    @Test
    void noCreaOtroSiYaHayUnAdmin() {
        assertThat(con(ClientePrueba.emailUnico(), CLAVE_ADMIN).crearSiHaceFalta()).isTrue();
        assertThat(con(ClientePrueba.emailUnico(), CLAVE_ADMIN).crearSiHaceFalta()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE rol = 'admin'", Integer.class)).isEqualTo(1);
    }

    @Test
    void sinConfiguracionNoHaceNada() {
        assertThat(con(null, null).crearSiHaceFalta()).isFalse();
        assertThat(con("", "").crearSiHaceFalta()).isFalse();
        assertThat(con(ClientePrueba.emailUnico(), "").crearSiHaceFalta()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE rol = 'admin'", Integer.class)).isZero();
    }

    @Test
    void unaContrasenaInvalidaAvisaSinElValorYNoCrea(CapturedOutput salida) {
        String email = ClientePrueba.emailUnico();
        String debil = "debil123";

        assertThat(con(email, debil).crearSiHaceFalta()).isFalse();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE email = ?", Integer.class, email)).isZero();
        assertThat(salida.getAll()).contains("TIZA_ADMIN_PASSWORD no cumple la regla")
                .doesNotContain(debil).doesNotContain(email);
        // Mismas reglas que el registro: sin digitos, sin letras, demasiado larga.
        for (String mala : new String[] {"soloLetrasSinNumeros", "12345678901234", "a1".repeat(37)}) {
            assertThat(con(ClientePrueba.emailUnico(), mala).crearSiHaceFalta()).as(mala).isFalse();
        }
    }

    @Test
    void unCorreoInvalidoAvisaSinElValorYNoCrea(CapturedOutput salida) {
        assertThat(con("esto-no-es-un-correo", CLAVE_ADMIN).crearSiHaceFalta()).isFalse();
        assertThat(salida.getAll()).contains("TIZA_ADMIN_EMAIL no es un correo válido")
                .doesNotContain("esto-no-es-un-correo").doesNotContain(CLAVE_ADMIN);
    }

    @Test
    void unCorreoDeUnaCuentaNormalNoSePromueve() throws Exception {
        ClientePrueba.Cuenta normal = cliente().registrar();

        assertThat(con(normal.email(), CLAVE_ADMIN).crearSiHaceFalta()).isFalse();

        assertThat(jdbc.queryForObject("SELECT rol FROM usuario WHERE email = ?", String.class, normal.email()))
                .isEqualTo("usuario");
        // Sigue entrando con su contrasena original.
        assertThat(cliente().login(normal.email(), normal.password()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void laContrasenaNuncaSeEscribeEnElLogDeUnaCreacionCorrecta(CapturedOutput salida) {
        assertThat(con(ClientePrueba.emailUnico(), CLAVE_ADMIN).crearSiHaceFalta()).isTrue();
        assertThat(salida.getAll()).contains("Administrador inicial creado").doesNotContain(CLAVE_ADMIN);
    }
}
