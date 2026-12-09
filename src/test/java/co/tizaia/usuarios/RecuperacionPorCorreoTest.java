package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.Aad;
import co.tizaia.cripto.Cifrado;
import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioCripto;
import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Recuperar la contrasena con el enlace enviado al correo confirmado. */
class RecuperacionPorCorreoTest extends PruebaAcceso {

    private static final String NUEVA = "Nueva-Clave-2027";
    private static final String GENERICO = "El enlace no es válido o ya venció.";
    private static final String TEXTO = "contenido previo y confidencial";

    @Autowired
    private ServicioCripto cripto;

    @Autowired
    private ServicioLlaves llaves;

    @Autowired
    private RepositorioLlaves repositorioLlaves;

    private MvcResult solicitar(ClientePrueba nav, String email) throws Exception {
        return nav.post("/api/auth/recuperar/solicitar", Map.of("email", email));
    }

    private MvcResult restablecer(ClientePrueba nav, String token, String password) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("token", token);
        m.put("password", password);
        m.put("password_confirmacion", password);
        return nav.post("/api/auth/recuperar/correo", m);
    }

    private String tokenRecuperacion(String email) {
        return correo.ultimoToken(email, ASUNTO_RECUPERAR).orElseThrow();
    }

    private Cifrado cifrarCon(ClientePrueba nav, long id) {
        LlaveAbierta llave = (LlaveAbierta) nav.sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);
        return cripto.cifrarTexto(llave, TEXTO, Aad.mensaje(id, 1L, 1L, Aad.AUTOR_USUARIO));
    }

    private String descifrarConPassword(long id, String password, Cifrado cifrado) {
        LlaveUsuario fila = repositorioLlaves.findById(id).orElseThrow();
        try (LlaveAbierta dek = llaves.abrirConPassword(fila.sobrePassword(), password.toCharArray(), id)) {
            return cripto.descifrarTexto(dek, cifrado, Aad.mensaje(id, 1L, 1L, Aad.AUTOR_USUARIO));
        }
    }

    @Test
    void flujoCompletoConservaElHistorialYCierraLasSesiones() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = registrarVerificada(nav);
        long id = idUsuario(cuenta.email());
        Cifrado cifrado = cifrarCon(nav, id);
        ClientePrueba otroNavegador = cliente();
        assertThat(otroNavegador.login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);

        ClientePrueba anonimo = cliente();
        MvcResult pedido = solicitar(anonimo, cuenta.email());
        assertThat(pedido.getResponse().getStatus()).isEqualTo(200);
        String texto = correo.ultimo(cuenta.email(), ASUNTO_RECUPERAR).orElseThrow().texto();
        assertThat(texto).contains("http://localhost:8080/recuperar/nueva#t=").contains("30 minutos");

        MvcResult r = restablecer(anonimo, tokenRecuperacion(cuenta.email()), NUEVA);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("siguiente").asString()).isEqualTo("/login");

        // Sesiones cerradas, contraseña vieja rechazada y la nueva entra.
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        assertThat(otroNavegador.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(401);
        ClientePrueba nuevo = cliente();
        assertThat(nuevo.login(cuenta.email(), NUEVA).getResponse().getStatus()).isEqualTo(200);
        // La misma DEK: lo cifrado antes sigue legible con la contraseña nueva.
        assertThat(descifrarConPassword(id, NUEVA, cifrado)).isEqualTo(TEXTO);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'recuperacion.ok' AND email = ? "
                + "AND detalle LIKE '%correo%'", Integer.class, cuenta.email())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'recuperacion.solicitada' AND email = ?",
                Integer.class, cuenta.email())).isEqualTo(1);
    }

    @Test
    void elCodigoDeRecuperacionSigueSirviendoDespues() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = registrarVerificada(nav);
        solicitar(cliente(), cuenta.email());
        assertThat(restablecer(cliente(), tokenRecuperacion(cuenta.email()), NUEVA).getResponse().getStatus())
                .isEqualTo(200);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("email", cuenta.email());
        m.put("codigo", cuenta.codigo());
        m.put("password", "Otra-Clave-2028");
        m.put("password_confirmacion", "Otra-Clave-2028");
        assertThat(cliente().post("/api/auth/recuperar", m).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void elEnlaceEsDeUnSoloUso() throws Exception {
        Cuenta cuenta = registrarVerificada(cliente());
        solicitar(cliente(), cuenta.email());
        String token = tokenRecuperacion(cuenta.email());
        assertThat(restablecer(cliente(), token, NUEVA).getResponse().getStatus()).isEqualTo(200);
        MvcResult otra = restablecer(cliente(), token, "Tercera-Clave-2029");
        assertThat(otra.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(otra).get("error").asString()).isEqualTo(GENERICO);
        assertThat(cliente().login(cuenta.email(), NUEVA).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void elEnlaceVenceALos30Minutos() throws Exception {
        Cuenta cuenta = registrarVerificada(cliente());
        solicitar(cliente(), cuenta.email());
        String token = tokenRecuperacion(cuenta.email());
        reloj.avanzar(Duration.ofMinutes(30).plusSeconds(1));
        MvcResult r = restablecer(cliente(), token, NUEVA);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("error").asString()).isEqualTo(GENERICO);
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void unNuevoEnlaceInvalidaElAnterior() throws Exception {
        Cuenta cuenta = registrarVerificada(cliente());
        solicitar(cliente(), cuenta.email());
        String primero = tokenRecuperacion(cuenta.email());
        solicitar(cliente(), cuenta.email());
        String segundo = tokenRecuperacion(cuenta.email());
        assertThat(segundo).isNotEqualTo(primero);
        assertThat(restablecer(cliente(), primero, NUEVA).getResponse().getStatus()).isEqualTo(400);
        assertThat(restablecer(cliente(), segundo, NUEVA).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void correoSinConfirmarNoRecibeEnlaceYLaRespuestaEsIdentica() throws Exception {
        Cuenta sinConfirmar = cliente().registrar();
        Cuenta confirmada = registrarVerificada(cliente());
        MvcResult a = solicitar(cliente(), sinConfirmar.email());
        MvcResult b = solicitar(cliente(), confirmada.email());
        MvcResult c = solicitar(cliente(), "no.existe." + ClientePrueba.emailUnico());
        assertThat(correo.ultimo(sinConfirmar.email(), ASUNTO_RECUPERAR)).isEmpty();
        assertThat(correo.ultimo(confirmada.email(), ASUNTO_RECUPERAR)).isPresent();
        for (MvcResult r : new MvcResult[] {a, b, c}) {
            assertThat(r.getResponse().getStatus()).isEqualTo(200);
        }
        String esperado = ClientePrueba.texto(a);
        assertThat(ClientePrueba.texto(b)).isEqualTo(esperado);
        assertThat(ClientePrueba.texto(c)).isEqualTo(esperado);
        assertThat(ClientePrueba.json(a).get("mensaje").asString()).contains("Si el correo está registrado");
    }

    @Test
    void cuentaSuspendidaTambienRecibeEnlace() throws Exception {
        Cuenta cuenta = registrarVerificada(cliente());
        jdbc.update("UPDATE usuario SET estado = 'suspendido' WHERE email = ?", cuenta.email());
        assertThat(solicitar(cliente(), cuenta.email()).getResponse().getStatus()).isEqualTo(200);
        assertThat(correo.ultimo(cuenta.email(), ASUNTO_RECUPERAR)).isPresent();
    }

    @Test
    void cuentaSinRespaldoNoRecibeEnlace() throws Exception {
        Cuenta cuenta = registrarVerificada(cliente());
        jdbc.update("UPDATE llave_usuario SET iv_respaldo = NULL, dek_respaldo = NULL WHERE usuario_id = ?",
                idUsuario(cuenta.email()));
        solicitar(cliente(), cuenta.email());
        assertThat(correo.ultimo(cuenta.email(), ASUNTO_RECUPERAR)).isEmpty();
    }

    @Test
    void correoMalFormadoEsErrorDeFormato() throws Exception {
        MvcResult r = solicitar(cliente(), "no-es-correo");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").has("email")).isTrue();
    }

    @Test
    void contrasenaDebilNoConsumeElEnlace() throws Exception {
        Cuenta cuenta = registrarVerificada(cliente());
        solicitar(cliente(), cuenta.email());
        String token = tokenRecuperacion(cuenta.email());
        MvcResult debil = restablecer(cliente(), token, "corta");
        assertThat(debil.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(debil).get("campos").has("password")).isTrue();
        assertThat(restablecer(cliente(), token, NUEVA).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void elEnlaceDeConfirmacionNoSirveParaRecuperar() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        String tokenConfirmacion = correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow();
        MvcResult r = restablecer(cliente(), tokenConfirmacion, NUEVA);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void siCambiaElCorreoElEnlaceYaNoVale() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = registrarVerificada(nav);
        solicitar(cliente(), cuenta.email());
        String token = tokenRecuperacion(cuenta.email());
        Map<String, Object> cambio = new LinkedHashMap<>();
        cambio.put("email", ClientePrueba.emailUnico());
        cambio.put("correo_confirmado", false);
        cambio.put("actual", cuenta.password());
        assertThat(nav.post("/api/auth/correo", cambio).getResponse().getStatus()).isEqualTo(200);
        assertThat(restablecer(cliente(), token, NUEVA).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void despuesDeSolicitarMuchasVecesResponde429() throws Exception {
        Cuenta cuenta = registrarVerificada(cliente());
        ClientePrueba nav = cliente();
        for (int i = 0; i < 3; i++) {
            assertThat(solicitar(nav, cuenta.email()).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(solicitar(nav, cuenta.email()).getResponse().getStatus()).isEqualTo(429);
        // El limite tambien aplica a un correo que no existe: no distingue cuentas.
        String inexistente = "no.existe." + ClientePrueba.emailUnico();
        ClientePrueba otro = cliente();
        for (int i = 0; i < 3; i++) {
            assertThat(solicitar(otro, inexistente).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(solicitar(otro, inexistente).getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void tokensInventadosDan400GenericoYSeLimitanPorIp() throws Exception {
        ClientePrueba nav = cliente();
        JsonNode primero = null;
        for (int i = 0; i < 30; i++) {
            MvcResult r = restablecer(nav, "B".repeat(43), NUEVA);
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            if (primero == null) {
                primero = ClientePrueba.json(r);
                assertThat(primero.get("error").asString()).isEqualTo(GENERICO);
            }
        }
        assertThat(restablecer(nav, "B".repeat(43), NUEVA).getResponse().getStatus()).isEqualTo(429);
    }
}
