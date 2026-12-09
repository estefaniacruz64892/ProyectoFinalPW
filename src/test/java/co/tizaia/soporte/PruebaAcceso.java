package co.tizaia.soporte;

import co.tizaia.soporte.ClientePrueba.Cuenta;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Base de las pruebas de cuentas y sesion: criptografia barata y acceso directo a la base. */
@Import(CriptoRapida.class)
public abstract class PruebaAcceso extends PruebaIntegracion {

    /** Asunto (o parte) de los correos de confirmacion y de recuperacion. */
    protected static final String ASUNTO_CONFIRMAR = "Confirma tu correo";
    protected static final String ASUNTO_RECUPERAR = "Restablece tu contraseña";

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected CorreoEspia correo;

    @BeforeEach
    void restablecerCorreo() {
        correo.limpiar();
    }

    protected ClientePrueba cliente() {
        return new ClientePrueba(mvc);
    }

    /** Confirma el correo de la cuenta usando el enlace que recibio (el token sale del correo capturado). */
    protected void verificarCorreo(ClientePrueba nav, String email) throws Exception {
        String token = correo.ultimoToken(email, ASUNTO_CONFIRMAR).orElseThrow();
        int estado = nav.post("/api/auth/verificar", Map.of("token", token)).getResponse().getStatus();
        if (estado != 200) {
            throw new IllegalStateException("Verificacion fallida: " + estado);
        }
    }

    /** Registra una cuenta nueva y confirma su correo. */
    protected Cuenta registrarVerificada(ClientePrueba nav) throws Exception {
        Cuenta cuenta = nav.registrar();
        verificarCorreo(nav, cuenta.email());
        return cuenta;
    }

    protected long idUsuario(String email) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
    }
}
