package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Errores de escritura del correo, confirmacion por enlace, reenvio y correccion del correo. */
class VerificacionCorreoTest extends PruebaAcceso {

    private static final String GENERICO = "El enlace no es válido o ya venció.";

    private MvcResult verificar(ClientePrueba nav, String token) throws Exception {
        return nav.post("/api/auth/verificar", Map.of("token", token));
    }

    private Object verificado(String email) {
        return jdbc.queryForObject("SELECT email_verificado FROM usuario WHERE email = ?", Object.class, email);
    }

    private Map<String, Object> cambio(String email, boolean confirmado, String actual) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("email", email);
        m.put("correo_confirmado", confirmado);
        m.put("actual", actual);
        return m;
    }

    // ------------------------------------------------------------ errores de escritura

    @Test
    void registroConErrorDeEscrituraPideConfirmar() throws Exception {
        ClientePrueba nav = cliente();
        Map<String, Object> cuerpo = ClientePrueba.cuerpoRegistro("ana.perez@gmial.com", ClientePrueba.CLAVE);
        MvcResult r = nav.post("/api/auth/registro", cuerpo);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        JsonNode json = ClientePrueba.json(r);
        assertThat(json.get("campos").get("email").asString()).isEqualTo("¿Quisiste decir ana.perez@gmail.com?");
        assertThat(json.get("sugerencia").asString()).isEqualTo("ana.perez@gmail.com");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE email = ?", Integer.class,
                "ana.perez@gmial.com")).isZero();
    }

    @Test
    void registroConCorreoConfirmadoSeAcepta() throws Exception {
        ClientePrueba nav = cliente();
        String email = "u" + System.nanoTime() + "@gmial.com";
        Map<String, Object> cuerpo = ClientePrueba.cuerpoRegistro(email, ClientePrueba.CLAVE);
        cuerpo.put("correo_confirmado", true);
        assertThat(nav.post("/api/auth/registro", cuerpo).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void registroSinErrorDeEscrituraNoLlevaSugerencia() throws Exception {
        ClientePrueba nav = cliente();
        Map<String, Object> cuerpo = ClientePrueba.cuerpoRegistro("sin-arroba", ClientePrueba.CLAVE);
        MvcResult r = nav.post("/api/auth/registro", cuerpo);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).has("sugerencia")).isFalse();
    }

    // ------------------------------------------------------------ confirmacion

    @Test
    void registroEnviaElEnlaceYLaCuentaNaceSinConfirmar() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        assertThat(verificado(cuenta.email())).isNull();
        CorreoMensaje m = new CorreoMensaje(correo.ultimo(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow());
        assertThat(m.texto()).contains("http://localhost:8080/verificar#t=").doesNotContain("?t=");
        assertThat(ClientePrueba.json(nav.get("/api/auth/yo")).get("email_verificado").asBoolean()).isFalse();
        // En la base solo queda el SHA-256, nunca el token.
        String token = correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM token_correo WHERE hash = decode(?, 'base64')",
                Integer.class, java.util.Base64.getEncoder().encodeToString(
                        java.security.MessageDigest.getInstance("SHA-256")
                                .digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII))))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE detalle LIKE ?", Integer.class,
                "%" + token + "%")).isZero();
    }

    @Test
    void elEnlaceValidoConfirmaElCorreo() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        verificarCorreo(nav, cuenta.email());
        assertThat(verificado(cuenta.email())).isNotNull();
        assertThat(ClientePrueba.json(nav.get("/api/auth/yo")).get("email_verificado").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'correo.verificado' AND email = ?",
                Integer.class, cuenta.email())).isEqualTo(1);
    }

    @Test
    void elEnlaceNoSirveDosVeces() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        String token = correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow();
        assertThat(verificar(nav, token).getResponse().getStatus()).isEqualTo(200);
        MvcResult otra = verificar(cliente(), token);
        assertThat(otra.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(otra).get("error").asString()).isEqualTo(GENERICO);
    }

    @Test
    void elEnlaceVenceALas48Horas() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        String token = correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow();
        reloj.avanzar(Duration.ofHours(48).plusSeconds(1));
        assertThat(verificar(nav, token).getResponse().getStatus()).isEqualTo(400);
        assertThat(verificado(cuenta.email())).isNull();
    }

    @Test
    void tokensInventadosOMalFormadosDan400Generico() throws Exception {
        ClientePrueba nav = cliente();
        for (String token : new String[] {"A".repeat(43), "corto", "", "' OR 1=1 --", "A".repeat(500)}) {
            MvcResult r = verificar(nav, token);
            assertThat(r.getResponse().getStatus()).as(token).isEqualTo(400);
            assertThat(ClientePrueba.json(r).get("error").asString()).isEqualTo(GENERICO);
        }
    }

    @Test
    void reenviarInvalidaElEnlaceAnterior() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        String viejo = correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow();
        assertThat(nav.post("/api/auth/verificar/reenviar", Map.of()).getResponse().getStatus()).isEqualTo(200);
        String nuevo = correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow();
        assertThat(nuevo).isNotEqualTo(viejo);
        assertThat(verificar(cliente(), viejo).getResponse().getStatus()).isEqualTo(400);
        assertThat(verificar(cliente(), nuevo).getResponse().getStatus()).isEqualTo(200);
        // Ya confirmado: no hay nada que reenviar.
        assertThat(nav.post("/api/auth/verificar/reenviar", Map.of()).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void reenviarExigeSesion() throws Exception {
        assertThat(cliente().post("/api/auth/verificar/reenviar", Map.of()).getResponse().getStatus()).isEqualTo(401);
    }

    // ------------------------------------------------------------ corregir el correo

    @Test
    void cambiarElCorreoInvalidaElEnlaceViejoYConfirmaElNuevo() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        String viejo = correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR).orElseThrow();
        String nuevoCorreo = ClientePrueba.emailUnico();
        MvcResult r = nav.post("/api/auth/correo", cambio(nuevoCorreo, false, cuenta.password()));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE email = ?", Integer.class, nuevoCorreo))
                .isEqualTo(1);
        assertThat(verificado(nuevoCorreo)).isNull();
        // El enlace del correo anterior ya no vale.
        assertThat(verificar(cliente(), viejo).getResponse().getStatus()).isEqualTo(400);
        // El nuevo correo recibe su enlace y lo confirma.
        verificarCorreo(nav, nuevoCorreo);
        assertThat(verificado(nuevoCorreo)).isNotNull();
        // La sesion sigue abierta y se puede entrar con el correo nuevo.
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(200);
        assertThat(cliente().login(nuevoCorreo, cuenta.password()).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'correo.cambiado' AND email = ?",
                Integer.class, nuevoCorreo)).isEqualTo(1);
    }

    @Test
    void cambiarElCorreoExigeLaContrasenaActual() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        MvcResult r = nav.post("/api/auth/correo", cambio(ClientePrueba.emailUnico(), false, "Otra-Clave-2026"));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").has("actual")).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE email = ?", Integer.class,
                cuenta.email())).isEqualTo(1);
    }

    @Test
    void cambiarAUnCorreoYaRegistradoDa409() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        Cuenta otra = cliente().registrar();
        MvcResult r = nav.post("/api/auth/correo", cambio(otra.email(), false, cuenta.password()));
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void cambiarElCorreoTambienAvisaDeErroresDeEscritura() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        MvcResult r = nav.post("/api/auth/correo", cambio("ana.nueva@hotmial.com", false, cuenta.password()));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("sugerencia").asString()).isEqualTo("ana.nueva@hotmail.com");
    }

    // ------------------------------------------------------------ correo y respaldo

    @Test
    void siFallaElEnvioLaPeticionNoSeRompeYQuedaAuditado() throws Exception {
        correo.simularFallo(true);
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'correo.fallido' AND email = ?",
                Integer.class, cuenta.email())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'correo.fallido' AND detalle LIKE '%http%'",
                Integer.class)).isZero();
        // Se puede pedir otro enlace cuando el correo vuelve a funcionar.
        correo.simularFallo(false);
        assertThat(nav.post("/api/auth/verificar/reenviar", Map.of()).getResponse().getStatus()).isEqualTo(200);
        assertThat(correo.ultimoToken(cuenta.email(), ASUNTO_CONFIRMAR)).isPresent();
    }

    @Test
    void elRegistroCreaElRespaldoDeLaLlave() throws Exception {
        Cuenta cuenta = cliente().registrar();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM llave_usuario WHERE usuario_id = ? "
                + "AND iv_respaldo IS NOT NULL AND dek_respaldo IS NOT NULL", Integer.class, idUsuario(cuenta.email())))
                .isEqualTo(1);
    }

    @Test
    void unaCuentaAntiguaRecibeElRespaldoAlIniciarSesion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idUsuario(cuenta.email());
        jdbc.update("UPDATE llave_usuario SET iv_respaldo = NULL, dek_respaldo = NULL WHERE usuario_id = ?", id);
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM llave_usuario WHERE usuario_id = ? "
                + "AND iv_respaldo IS NOT NULL AND dek_respaldo IS NOT NULL", Integer.class, id)).isEqualTo(1);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private LimpiezaTokensCorreo limpieza;

    @Test
    void laLimpiezaBorraSoloLosTokensVencidosHaceMasDeSieteDias() throws Exception {
        Cuenta cuenta = cliente().registrar();
        assertThat(limpieza.purgar()).isZero();
        reloj.avanzar(Duration.ofHours(48).plusDays(7).plusMinutes(1));
        assertThat(limpieza.purgar()).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM token_correo WHERE usuario_id = ?", Integer.class,
                idUsuario(cuenta.email()))).isZero();
    }

    /** Pequeño contenedor para leer el texto del correo capturado. */
    private record CorreoMensaje(co.tizaia.soporte.CorreoEspia.Mensaje mensaje) {
        String texto() {
            return mensaje.texto();
        }
    }
}
