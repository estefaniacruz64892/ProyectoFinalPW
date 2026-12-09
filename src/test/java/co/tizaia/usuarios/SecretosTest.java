package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MvcResult;

/** Ninguna respuesta, log ni evento contiene contrasenas ni codigos de recuperacion. */
@ExtendWith(OutputCaptureExtension.class)
class SecretosTest extends PruebaAcceso {

    private static final String CLAVE = "Zq9-Secreta-Unica-4417";
    private static final String NUEVA = "Wv3-Otra-Secreta-8820";
    private static final String ERRADA = "Xk7-Errada-Unica-1193";

    @Test
    void elFlujoCompletoNoFiltraSecretosAUnaRespuestaNiAlLogNiAlaAuditoria(CapturedOutput salida) throws Exception {
        List<MvcResult> respuestas = new ArrayList<>();
        ClientePrueba nav = cliente();
        String email = ClientePrueba.emailUnico();

        MvcResult registro = nav.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(email, CLAVE));
        String codigo1 = ClientePrueba.json(registro).get("codigo_recuperacion").asString();
        respuestas.add(nav.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(email, CLAVE))); // 409
        respuestas.add(nav.login(email, ERRADA));
        respuestas.add(nav.login(email, CLAVE));
        respuestas.add(nav.get("/api/auth/yo"));
        respuestas.add(nav.get("/configuracion"));
        respuestas.add(nav.post("/api/auth/password", Map.of("actual", ERRADA, "nueva", NUEVA, "confirmacion", NUEVA)));
        MvcResult cambio = nav.post("/api/auth/password", Map.of("actual", CLAVE, "nueva", NUEVA, "confirmacion", NUEVA));
        respuestas.add(cambio);
        MvcResult codigo = nav.post("/api/auth/codigo", Map.of("actual", NUEVA));
        String codigo2 = ClientePrueba.json(codigo).get("codigo_recuperacion").asString();
        respuestas.add(nav.post("/api/auth/codigo", Map.of("actual", ERRADA)));
        respuestas.add(cliente().post("/api/auth/recuperar", Map.of("email", email, "codigo", "0000-0000-0000-0000-0000-0000-0000-0000",
                "password", NUEVA, "password_confirmacion", NUEVA)));
        MvcResult recuperado = cliente().post("/api/auth/recuperar", Map.of("email", email, "codigo", codigo2,
                "password", CLAVE, "password_confirmacion", CLAVE));
        String codigo3 = ClientePrueba.json(recuperado).get("codigo_recuperacion").asString();
        respuestas.add(nav.logout());

        // Ninguna respuesta repite una contrasena. Los codigos solo aparecen en la que los entrega.
        for (MvcResult r : respuestas) {
            String cuerpo = ClientePrueba.texto(r);
            assertThat(cuerpo).doesNotContain(CLAVE, NUEVA, ERRADA, codigo1, codigo2, codigo3);
        }
        assertThat(ClientePrueba.texto(cambio)).doesNotContain(CLAVE, NUEVA);

        // Ni el log ni la auditoria.
        String log = salida.getAll();
        assertThat(log).doesNotContain(CLAVE, NUEVA, ERRADA, codigo1, codigo2, codigo3);
        String eventos = String.join("\n", jdbc.queryForList(
                "SELECT coalesce(email, '') || '|' || coalesce(ip, '') || '|' || detalle FROM evento", String.class));
        assertThat(eventos).doesNotContain(CLAVE, NUEVA, ERRADA, codigo1, codigo2, codigo3);
        String sinGuiones1 = codigo1.replace("-", "");
        assertThat(eventos).doesNotContain(sinGuiones1).doesNotContain(codigo3.replace("-", ""));
    }

    @Test
    void unErrorInternoNoExponeDetallesNiLaContrasena(CapturedOutput salida) throws Exception {
        ClientePrueba.Cuenta cuenta = cliente().registrar(ClientePrueba.emailUnico(), CLAVE);
        jdbc.update("UPDATE llave_usuario SET dek_password = decode(repeat('cd', 48), 'hex') WHERE usuario_id = "
                + "(SELECT id FROM usuario WHERE email = ?)", cuenta.email());

        MvcResult r = cliente().login(cuenta.email(), CLAVE);

        assertThat(r.getResponse().getStatus()).isEqualTo(500);
        assertThat(ClientePrueba.texto(r)).doesNotContain(CLAVE, cuenta.email(), "Exception", "at co.tizaia");
        assertThat(salida.getAll()).doesNotContain(CLAVE);
    }
}
