package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.tizaia.cripto.Aad;
import co.tizaia.cripto.Cifrado;
import co.tizaia.cripto.CodigoRecuperacion;
import co.tizaia.cripto.ErrorCripto;
import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioCripto;
import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/** Cambio de contrasena y emision de codigo de recuperacion (con sesion iniciada). */
class PasswordYCodigoTest extends PruebaAcceso {

    private static final String NUEVA = "Nueva-Clave-2027";
    private static final String TEXTO = "contenido previo y confidencial";

    @Autowired
    private ServicioCripto cripto;

    @Autowired
    private ServicioLlaves llaves;

    @Autowired
    private RepositorioLlaves repositorioLlaves;

    private long idDe(String email) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
    }

    private ClientePrueba conSesion(Cuenta cuenta) throws Exception {
        ClientePrueba nav = cliente();
        assertThat(nav.login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
        return nav;
    }

    private static Map<String, String> cambio(String actual, String nueva, String confirmacion) {
        return Map.of("actual", actual, "nueva", nueva, "confirmacion", confirmacion);
    }

    private static byte[] aad(long usuarioId) {
        return Aad.mensaje(usuarioId, 1L, 1L, Aad.AUTOR_USUARIO);
    }

    /** Cifra contenido con la DEK que la sesion tiene abierta. */
    private Cifrado cifrarConSesion(ClientePrueba nav, long usuarioId) {
        LlaveAbierta llave = (LlaveAbierta) nav.sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);
        return cripto.cifrarTexto(llave, TEXTO, aad(usuarioId));
    }

    /** Abre la DEK guardada en la base con la contrasena y descifra: prueba que la DEK sigue siendo la misma. */
    private String descifrarConPassword(long usuarioId, String password, Cifrado cifrado) {
        LlaveUsuario fila = repositorioLlaves.findById(usuarioId).orElseThrow();
        try (LlaveAbierta dek = llaves.abrirConPassword(fila.sobrePassword(), password.toCharArray(), usuarioId)) {
            return cripto.descifrarTexto(dek, cifrado, aad(usuarioId));
        }
    }

    private String descifrarConCodigo(long usuarioId, String codigo, Cifrado cifrado) {
        LlaveUsuario fila = repositorioLlaves.findById(usuarioId).orElseThrow();
        try (CodigoRecuperacion leido = CodigoRecuperacion.leer(codigo).orElseThrow();
             LlaveAbierta dek = llaves.abrirConCodigo(fila.sobreCodigo().orElseThrow(), leido, usuarioId)) {
            return cripto.descifrarTexto(dek, cifrado, aad(usuarioId));
        }
    }

    // ------------------------------------------------------------ contrasena

    @Test
    void cambiarLaContrasenaCierraLasOtrasSesionesYMantieneLaActual() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idDe(cuenta.email());
        ClientePrueba actual = conSesion(cuenta);
        ClientePrueba otra = conSesion(cuenta);
        LlaveAbierta llaveOtra = (LlaveAbierta) otra.sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);
        Cifrado previo = cifrarConSesion(actual, id);
        String hashAntes = jdbc.queryForObject("SELECT password_hash FROM usuario WHERE id = ?", String.class, id);

        MvcResult r = actual.post("/api/auth/password", cambio(cuenta.password(), NUEVA, NUEVA));

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("ok").asBoolean()).isTrue();
        // Otras sesiones: cerradas al instante y con la llave borrada.
        assertThat(llaveOtra.estaAbierta()).isFalse();
        assertThat(otra.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        // La actual sigue (adopto la version nueva) y puede seguir cambiando cosas.
        assertThat(actual.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(200);
        assertThat(actual.post("/api/auth/perfil", Map.of("nombre", "Ana", "institucion", "Col", "cargo", "Rec"))
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT version_seguridad FROM usuario WHERE id = ?", Integer.class, id))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT password_hash FROM usuario WHERE id = ?", String.class, id))
                .isNotEqualTo(hashAntes);
        // La contrasena vieja ya no entra y la nueva si.
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(401);
        assertThat(cliente().login(cuenta.email(), NUEVA).getResponse().getStatus()).isEqualTo(200);
        // La MISMA DEK: lo cifrado antes se lee con la contrasena nueva.
        assertThat(descifrarConPassword(id, NUEVA, previo)).isEqualTo(TEXTO);
        assertThatThrownBy(() -> descifrarConPassword(id, cuenta.password(), previo)).isInstanceOf(ErrorCripto.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'password.cambiada' AND usuario_id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    @Test
    void cambiarLaContrasenaNoTocaElCodigoDeRecuperacion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idDe(cuenta.email());
        ClientePrueba nav = conSesion(cuenta);
        Cifrado previo = cifrarConSesion(nav, id);

        nav.post("/api/auth/password", cambio(cuenta.password(), NUEVA, NUEVA));

        assertThat(descifrarConCodigo(id, cuenta.codigo(), previo)).isEqualTo(TEXTO);
    }

    @Test
    void laContrasenaActualErradaEs400ConCamposActualYNoCambiaNada() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idDe(cuenta.email());
        ClientePrueba nav = conSesion(cuenta);

        MvcResult r = nav.post("/api/auth/password", cambio("Otra-Clave-9999", NUEVA, NUEVA));

        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").get("actual").asString()).isEqualTo("La contraseña actual no es correcta.");
        assertThat(jdbc.queryForObject("SELECT version_seguridad FROM usuario WHERE id = ?", Integer.class, id)).isZero();
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void lasContrasenasActualesErradasCuentanYSeBloquean() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        for (int i = 0; i < 5; i++) {
            assertThat(nav.post("/api/auth/password", cambio("Otra-Clave-9999", NUEVA, NUEVA)).getResponse().getStatus())
                    .isEqualTo(400);
        }
        MvcResult r = nav.post("/api/auth/password", cambio(cuenta.password(), NUEVA, NUEVA));
        assertThat(r.getResponse().getStatus()).isEqualTo(429);
        assertThat(ClientePrueba.json(r).get("error").asString())
                .isEqualTo("Demasiados intentos. Intenta de nuevo en unos minutos.");
        // El mismo contador frena la emision de codigo.
        assertThat(nav.post("/api/auth/codigo", Map.of("actual", cuenta.password())).getResponse().getStatus())
                .isEqualTo(429);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'login.bloqueado' AND usuario_id = ?",
                Integer.class, idDe(cuenta.email()))).isEqualTo(2);
    }

    @Test
    void laNuevaDebeSerDistintaDeLaActual() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        MvcResult r = nav.post("/api/auth/password", cambio(cuenta.password(), cuenta.password(), cuenta.password()));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").has("nueva")).isTrue();
    }

    @Test
    void laValidacionDeFormatoNoCuentaComoIntento() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        for (int i = 0; i < 10; i++) {
            MvcResult r = nav.post("/api/auth/password", cambio("", "corta", "otra"));
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            assertThat(ClientePrueba.json(r).get("campos").size()).isEqualTo(3);
        }
        assertThat(nav.post("/api/auth/password", cambio(cuenta.password(), NUEVA, NUEVA)).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void unExitoLimpiaLosFallosPrevios() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        for (int i = 0; i < 4; i++) {
            nav.post("/api/auth/password", cambio("Otra-Clave-9999", NUEVA, NUEVA));
        }
        assertThat(nav.post("/api/auth/password", cambio(cuenta.password(), NUEVA, NUEVA)).getResponse().getStatus())
                .isEqualTo(200);
        for (int i = 0; i < 4; i++) {
            assertThat(nav.post("/api/auth/password", cambio("Otra-Clave-9999", "Tercera-Clave-3", "Tercera-Clave-3"))
                    .getResponse().getStatus()).isEqualTo(400);
        }
    }

    @Test
    void sinSesionPasswordYCodigoSon401() throws Exception {
        ClientePrueba nav = cliente();
        nav.csrf();
        assertThat(nav.post("/api/auth/password", cambio("a", NUEVA, NUEVA)).getResponse().getStatus()).isEqualTo(401);
        assertThat(nav.post("/api/auth/codigo", Map.of("actual", "a")).getResponse().getStatus()).isEqualTo(401);
    }

    // ------------------------------------------------------------ codigo

    @Test
    void emitirCodigoReemplazaAlAnteriorYAbreLaMismaDek() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idDe(cuenta.email());
        ClientePrueba nav = conSesion(cuenta);
        ClientePrueba otra = conSesion(cuenta);
        Cifrado previo = cifrarConSesion(nav, id);

        MvcResult r = nav.post("/api/auth/codigo", Map.of("actual", cuenta.password()));

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String nuevo = ClientePrueba.json(r).get("codigo_recuperacion").asString();
        assertThat(nuevo).matches("^([0-9A-HJKMNP-TV-Z]{4}-){7}[0-9A-HJKMNP-TV-Z]{4}$").isNotEqualTo(cuenta.codigo());
        assertThat(descifrarConCodigo(id, nuevo, previo)).isEqualTo(TEXTO);
        assertThatThrownBy(() -> descifrarConCodigo(id, cuenta.codigo(), previo)).isInstanceOf(ErrorCripto.class);
        // No es un cambio de credenciales: las demas sesiones siguen vivas.
        assertThat(otra.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'codigo.emitido' AND usuario_id = ?",
                Integer.class, id)).isEqualTo(1);
        // El texto del codigo no queda en la base.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE detalle LIKE ?", Integer.class,
                "%" + nuevo.substring(0, 9) + "%")).isZero();
    }

    @Test
    void emitirCodigoConContrasenaErradaEs400ConCamposActual() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        MvcResult r = nav.post("/api/auth/codigo", Map.of("actual", "Otra-Clave-9999"));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").has("actual")).isTrue();
        assertThat(nav.post("/api/auth/codigo", Map.of("actual", "")).getResponse().getStatus()).isEqualTo(400);
        // El codigo original sigue valido.
        long id = idDe(cuenta.email());
        assertThat(descifrarConCodigo(id, cuenta.codigo(), cifrarConSesion(nav, id))).isEqualTo(TEXTO);
    }

    @Test
    void elAdministradorSinCodigoPuedeEmitirUnoNuevo() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idDe(cuenta.email());
        jdbc.update("UPDATE llave_usuario SET salt_codigo = NULL, iv_codigo = NULL, dek_codigo = NULL WHERE usuario_id = ?", id);
        ClientePrueba nav = conSesion(cuenta);
        Cifrado previo = cifrarConSesion(nav, id);

        MvcResult r = nav.post("/api/auth/codigo", Map.of("actual", cuenta.password()));

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(descifrarConCodigo(id, ClientePrueba.json(r).get("codigo_recuperacion").asString(), previo))
                .isEqualTo(TEXTO);
    }
}
