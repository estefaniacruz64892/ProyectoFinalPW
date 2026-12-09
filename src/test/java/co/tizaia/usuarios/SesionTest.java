package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

/** Sesion, CSRF, 401, logout, perfil, yo, expiracion y suspension. */
class SesionTest extends PruebaAcceso {

    @Autowired
    private SesionesActivas sesionesActivas;

    private ClientePrueba conSesion(Cuenta cuenta) throws Exception {
        ClientePrueba nav = cliente();
        assertThat(nav.login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
        return nav;
    }

    private long idDe(String email) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
    }

    private static LlaveAbierta llaveDe(MockHttpSession sesion) {
        return (LlaveAbierta) sesion.getAttribute(Autenticar.ATRIBUTO_LLAVE);
    }

    // ------------------------------------------------------------ CSRF

    @Test
    void sinTokenCsrfLasEscriturasSon403Json() throws Exception {
        ClientePrueba nav = cliente();
        nav.csrf(); // hay sesion y token, pero no se envia
        MvcResult r = nav.postSinCsrf("/api/auth/login", ClientePrueba.cuerpoLogin("a@x.co", "Clave-Prueba-2026"));
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        assertThat(r.getResponse().getContentType()).startsWith("application/json");
        assertThat(ClientePrueba.json(r).get("error").asString())
                .isEqualTo("Tu sesión cambió. Recarga la página e intenta de nuevo.");
    }

    @Test
    void tampocoValeUnTokenAjenoNiInventado() throws Exception {
        ClientePrueba a = cliente();
        ClientePrueba b = cliente();
        String tokenDeB = b.csrf();
        MvcResult ajeno = a.postConToken("/api/auth/login", ClientePrueba.cuerpoLogin("a@x.co", "x"), tokenDeB);
        assertThat(ajeno.getResponse().getStatus()).isEqualTo(403);
        assertThat(a.postConToken("/api/auth/login", ClientePrueba.cuerpoLogin("a@x.co", "x"), "inventado")
                .getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void sinSesionNiTokenLaEscrituraPublicaTambienEs403() throws Exception {
        MvcResult r = mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void elTokenDelMetaFuncionaPorCabeceraYCadaCargaTraeUnoDistinto() throws Exception {
        ClientePrueba nav = cliente();
        String primero = nav.csrf();
        // Otra carga de la misma pagina: token enmascarado distinto, ambos validos en la misma sesion.
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("name=\"csrf-token\" content=\"([^\"]+)\"")
                .matcher(ClientePrueba.texto(nav.get("/login")));
        assertThat(m.find()).isTrue();
        String segundo = m.group(1);
        assertThat(segundo).isNotEqualTo(primero);
        for (String token : new String[] {primero, segundo}) {
            // 400 de validacion = el token paso el filtro CSRF (si no, seria 403).
            assertThat(nav.postConToken("/api/auth/login", Map.of("email", "mal"), token).getResponse().getStatus())
                    .isEqualTo(400);
        }
    }

    @Test
    void elWebhookDePagosNoExigeCsrf() throws Exception {
        // Sin sesion ni token CSRF no debe ser 403 (CSRF) ni el 401 de "inicia sesion": llega al
        // controlador, que responde 401 por la firma del evento (no por falta de sesion).
        MvcResult r = mvc.perform(MockMvcRequestBuilders.post("/api/pagos/webhook")
                .contentType("application/json").content("{}")).andReturn();
        assertThat(r.getResponse().getStatus()).isNotEqualTo(403);
        assertThat(r.getResponse().getContentAsString()).contains("La firma del evento no es válida.")
                .doesNotContain("Debes iniciar sesión");
    }

    // ------------------------------------------------------------ 401 y redirecciones

    @Test
    void sinSesionLaApiPrivadaResponde401Json() throws Exception {
        MvcResult r = cliente().get("/api/auth/yo");
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(r.getResponse().getContentType()).startsWith("application/json");
        assertThat(ClientePrueba.json(r).get("error").asString()).isEqualTo("Debes iniciar sesión para continuar.");
    }

    @Test
    void cualquierRutaDeApiNoDeclaradaPublicaExigeSesionIncluidasLasInexistentes() throws Exception {
        for (String ruta : new String[] {"/api/casos", "/api/admin/resumen", "/api/ruta-que-no-existe", "/api/auth/perfil"}) {
            assertThat(cliente().get(ruta).getResponse().getStatus()).as(ruta).isEqualTo(401);
        }
    }

    @Test
    void lasVistasPrivadasRedirigenAlLoginConLaRutaCodificada() throws Exception {
        MvcResult r = cliente().get("/historial");
        assertThat(r.getResponse().getStatus()).isEqualTo(302);
        assertThat(r.getResponse().getRedirectedUrl()).isEqualTo("/login?siguiente=%2Fhistorial");
    }

    @Test
    void lasRutasPublicasNoPidenSesion() throws Exception {
        for (String ruta : new String[] {"/", "/login", "/registro", "/recuperar", "/planes", "/terminos", "/privacidad"}) {
            assertThat(cliente().get(ruta).getResponse().getStatus()).as(ruta).isEqualTo(200);
        }
        assertThat(cliente().get("/css/tiza.css").getResponse().getStatus()).isEqualTo(200);
        assertThat(cliente().get("/js/comun.js").getResponse().getStatus()).isEqualTo(200);
    }

    // ------------------------------------------------------------ yo y perfil

    @Test
    void yoDevuelveLaFormaDelContrato() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);

        JsonNode yo = ClientePrueba.json(nav.get("/api/auth/yo"));

        assertThat(yo.get("id").asLong()).isEqualTo(idDe(cuenta.email()));
        assertThat(yo.get("nombre").asString()).isEqualTo("Ana Pérez");
        assertThat(yo.get("email").asString()).isEqualTo(cuenta.email());
        assertThat(yo.get("institucion").asString()).isEqualTo("Colegio San José");
        assertThat(yo.get("cargo").asString()).isEqualTo("Rectora");
        assertThat(yo.get("rol").asString()).isEqualTo("pendiente");
        assertThat(ClientePrueba.textos(yo.get("permisos")))
                .containsExactly("cuenta.ver", "historial.ver", "pago.realizar");
        assertThat(yo.has("suscripcion")).isTrue();
        assertThat(yo.get("suscripcion").isNull()).isTrue();
        assertThat(yo.has("password_hash")).isFalse();
        assertThat(ClientePrueba.texto(nav.get("/api/auth/yo"))).doesNotContain("$2", cuenta.password());
    }

    @Test
    void perfilActualizaYSeVeEnYoYEnLaVista() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);

        MvcResult r = nav.post("/api/auth/perfil", Map.of("nombre", "  Beatriz Gómez ", "institucion", "Liceo Norte", "cargo", "Coordinadora"));

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("ok").asBoolean()).isTrue();
        JsonNode yo = ClientePrueba.json(nav.get("/api/auth/yo"));
        assertThat(yo.get("nombre").asString()).isEqualTo("Beatriz Gómez");
        assertThat(yo.get("institucion").asString()).isEqualTo("Liceo Norte");
        assertThat(yo.get("cargo").asString()).isEqualTo("Coordinadora");
        assertThat(ClientePrueba.texto(nav.get("/configuracion"))).contains("Beatriz Gómez");
    }

    @Test
    void perfilValidaConLosCamposDelFront() throws Exception {
        ClientePrueba nav = conSesion(cliente().registrar());
        MvcResult r = nav.post("/api/auth/perfil", Map.of("nombre", "A", "institucion", "x".repeat(161), "cargo", "Re\u0001c"));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").size()).isEqualTo(3);
    }

    @Test
    void perfilSinSesionEs401() throws Exception {
        ClientePrueba nav = cliente();
        nav.csrf();
        assertThat(nav.post("/api/auth/perfil", Map.of("nombre", "Ana", "institucion", "Col", "cargo", "Rec"))
                .getResponse().getStatus()).isEqualTo(401);
    }

    // ------------------------------------------------------------ logout

    @Test
    void logoutCierraLaSesionBorraLaLlaveYAudita() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        MockHttpSession sesion = nav.sesion();
        LlaveAbierta llave = llaveDe(sesion);
        assertThat(llave.estaAbierta()).isTrue();

        MvcResult r = nav.logout();

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("siguiente").asString()).isEqualTo("/login");
        assertThat(llave.estaAbierta()).isFalse();
        assertThat(sesion.isInvalid()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'logout' AND usuario_id = ?",
                Integer.class, idDe(cuenta.email()))).isEqualTo(1);
        // La sesion vieja ya no sirve.
        assertThat(cliente().conSesion(sesion).get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void logoutSinSesionResponde200IgualPeroRequiereCsrf() throws Exception {
        ClientePrueba nav = cliente();
        MvcResult r = nav.logout();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("siguiente").asString()).isEqualTo("/login");
        assertThat(cliente().postSinCsrf("/api/auth/logout", Map.of()).getResponse().getStatus()).isEqualTo(403);
    }

    // ------------------------------------------------------------ expiracion y suspension

    @Test
    void laSesionMuereALas8HorasDesdeSuCreacion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        MockHttpSession sesion = nav.sesion();
        LlaveAbierta llave = llaveDe(sesion);

        reloj.avanzar(Duration.ofHours(7).plusMinutes(59));
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(200);
        assertThat(llave.estaAbierta()).isTrue();

        reloj.avanzar(Duration.ofMinutes(1));
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        assertThat(llave.estaAbierta()).isFalse();
        assertThat(sesion.isInvalid()).isTrue();
    }

    @Test
    void unaSesionSinInstanteDeCreacionONiLlaveSeInvalida() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba sinInstante = conSesion(cuenta);
        sinInstante.sesion().removeAttribute(Autenticar.ATRIBUTO_CREADA);
        assertThat(sinInstante.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);

        ClientePrueba sinLlave = conSesion(cuenta);
        sinLlave.sesion().removeAttribute(Autenticar.ATRIBUTO_LLAVE); // al quitarla se cierra sola
        assertThat(sinLlave.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);

        ClientePrueba cerrada = conSesion(cuenta);
        llaveDe(cerrada.sesion()).close();
        assertThat(cerrada.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        assertThat(cerrada.sesion()).isNull();
    }

    @Test
    void laSuspensionCierraLaSesionEnLaSiguientePeticionYImpideNuevosLogin() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        MockHttpSession sesion = nav.sesion();
        LlaveAbierta llave = llaveDe(sesion);
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(200);

        jdbc.update("UPDATE usuario SET estado = 'suspendido' WHERE email = ?", cuenta.email());

        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        assertThat(llave.estaAbierta()).isFalse();
        assertThat(sesion.isInvalid()).isTrue();
        MvcResult login = cliente().login(cuenta.email(), cuenta.password());
        assertThat(login.getResponse().getStatus()).isEqualTo(401);
        assertThat(ClientePrueba.json(login).get("error").asString()).isEqualTo("Correo o contraseña incorrectos.");
    }

    @Test
    void invalidarTodasCierraAlInstanteTodasLasSesionesYSusLlaves() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba uno = conSesion(cuenta);
        ClientePrueba dos = conSesion(cuenta);
        LlaveAbierta llaveUno = llaveDe(uno.sesion());
        LlaveAbierta llaveDos = llaveDe(dos.sesion());

        sesionesActivas.invalidarTodas(idDe(cuenta.email()));

        // Sin ninguna peticion de por medio: la llave ya esta borrada.
        assertThat(llaveUno.estaAbierta()).isFalse();
        assertThat(llaveDos.estaAbierta()).isFalse();
        assertThat(sesionesActivas.cantidad(idDe(cuenta.email()))).isZero();
        assertThat(uno.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void laVersionDeSeguridadDistintaInvalidaLaSesion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        jdbc.update("UPDATE usuario SET version_seguridad = version_seguridad + 1 WHERE email = ?", cuenta.email());
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void unUsuarioBorradoInvalidaLaSesion() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        long id = idDe(cuenta.email());
        jdbc.update("DELETE FROM llave_usuario WHERE usuario_id = ?", id);
        jdbc.update("DELETE FROM usuario WHERE id = ?", id);
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void lasAutoridadesGuardadasEnLaSesionNuncaSeUsan() throws Exception {
        // Sesion "forjada" con autoridades de admin pero cuyo usuario es pendiente.
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = conSesion(cuenta);
        var forjado = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        forjado.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                .authenticated(new UsuarioSesion(idDe(cuenta.email()), 0), null,
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("admin.resumen"))));
        nav.sesion().setAttribute("SPRING_SECURITY_CONTEXT", forjado);

        JsonNode yo = ClientePrueba.json(nav.get("/api/auth/yo"));
        assertThat(yo.get("rol").asString()).isEqualTo("pendiente");
        assertThat(ClientePrueba.textos(yo.get("permisos"))).doesNotContain("admin.resumen");
        assertThat(nav.get("/admin").getResponse().getStatus()).isEqualTo(403);
    }
}
