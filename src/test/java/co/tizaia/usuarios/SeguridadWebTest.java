package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Cabeceras, cache, metodos y configuracion de cookie de la cadena de seguridad. */
class SeguridadWebTest extends PruebaAcceso {

    @Autowired
    private Environment entorno;

    @Autowired
    private UserDetailsService usuarios;

    @Test
    void laCspEsCompleta() throws Exception {
        String csp = cliente().get("/login").getResponse().getHeader("Content-Security-Policy");
        assertThat(csp).isNotNull().contains(
                "default-src 'self'",
                "script-src 'self'",
                "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
                "font-src 'self' https://fonts.gstatic.com",
                "img-src 'self' data:",
                "connect-src 'self'",
                "frame-ancestors 'none'",
                "form-action 'self'",
                "base-uri 'self'",
                "object-src 'none'");
    }

    @Test
    void otrasCabecerasDeSeguridadEnPaginasYApi() throws Exception {
        for (String ruta : new String[] {"/login", "/", "/api/auth/yo"}) {
            MockHttpServletResponse r = cliente().get(ruta).getResponse();
            assertThat(r.getHeader("Referrer-Policy")).as(ruta).isEqualTo("strict-origin-when-cross-origin");
            assertThat(r.getHeader("X-Content-Type-Options")).as(ruta).isEqualTo("nosniff");
            assertThat(r.getHeader("X-Frame-Options")).as(ruta).isEqualTo("DENY");
            assertThat(r.getHeader("Content-Security-Policy")).as(ruta).isNotNull();
        }
    }

    @Test
    void laApiLasVistasPrivadasYLasAnonimasNoSeCachean() throws Exception {
        ClientePrueba nav = cliente();
        assertThat(nav.get("/api/auth/yo").getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(nav.get("/login").getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(nav.get("/historial").getResponse().getHeader("Cache-Control")).isEqualTo("no-store"); // redireccion
        nav.registrar();
        assertThat(nav.get("/app").getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(nav.get("/configuracion").getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(nav.get("/api/auth/yo").getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void elCodigoDeRecuperacionNuncaSeCachea() throws Exception {
        ClientePrueba nav = cliente();
        var r = nav.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(ClientePrueba.emailUnico(), ClientePrueba.CLAVE));
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        assertThat(r.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void losEstaticosSiSePuedenCachear() throws Exception {
        for (String ruta : new String[] {"/css/tiza.css", "/js/comun.js", "/img/logo.png"}) {
            MockHttpServletResponse r = cliente().get(ruta).getResponse();
            assertThat(r.getStatus()).as(ruta).isEqualTo(200);
            assertThat(r.getHeader("Cache-Control")).as(ruta).isNotNull().doesNotContain("no-store").contains("max-age=3600");
        }
    }

    @Test
    void traceNoEstaPermitido() throws Exception {
        int estado = mvc.perform(MockMvcRequestBuilders.request(HttpMethod.TRACE, "/login")).andReturn().getResponse().getStatus();
        assertThat(estado).isBetween(400, 499);
        int api = mvc.perform(MockMvcRequestBuilders.request(HttpMethod.TRACE, "/api/auth/yo")).andReturn().getResponse().getStatus();
        assertThat(api).isBetween(400, 499);
    }

    @Test
    void noHayUsuarioPorDefectoNiFormLoginNiBasic() throws Exception {
        assertThat(usuarios).isInstanceOf(InMemoryUserDetailsManager.class);
        assertThat(((InMemoryUserDetailsManager) usuarios).userExists("user")).isFalse();
        // /login (de Spring) no existe como POST: no hay formLogin; y HTTP Basic no autentica.
        assertThat(mvc.perform(MockMvcRequestBuilders.get("/api/auth/yo")
                .header("Authorization", "Basic dXNlcjpwYXNz")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(MockMvcRequestBuilders.get("/api/auth/yo")
                .header("Authorization", "Basic dXNlcjpwYXNz")).andReturn().getResponse().getHeader("WWW-Authenticate"))
                .isNull();
    }

    @Test
    void lasVistasAnonimasNoGuardanLaRutaPedidaEnLaSesion() throws Exception {
        // Sin request cache: pedir una vista privada no crea sesion.
        var r = mvc.perform(MockMvcRequestBuilders.get("/historial")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(302);
        assertThat(r.getRequest().getSession(false)).isNull();
    }

    @Test
    void laCookieDeSesionYSusAtributosEstanConfigurados() {
        assertThat(entorno.getProperty("server.servlet.session.cookie.name")).isEqualTo("TIZASESION");
        assertThat(entorno.getProperty("server.servlet.session.cookie.http-only")).isEqualTo("true");
        assertThat(entorno.getProperty("server.servlet.session.cookie.same-site")).isEqualToIgnoringCase("lax");
        assertThat(entorno.getProperty("server.servlet.session.persistent")).isEqualTo("false");
        assertThat(entorno.getProperty("server.servlet.session.timeout")).isEqualTo("30m");
        assertThat(entorno.getProperty("server.servlet.session.tracking-modes")).isEqualTo("cookie");
        assertThat(entorno.getProperty("server.servlet.session.cookie.secure")).isEqualTo("false"); // configurable por TIZA_COOKIE_SECURE
    }
}
