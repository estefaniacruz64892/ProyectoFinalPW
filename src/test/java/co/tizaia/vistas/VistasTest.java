package co.tizaia.vistas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

class VistasTest extends PruebaVistas {

    private static final List<String> PUBLICAS = List.of(
            "/", "/login", "/registro", "/recuperar", "/planes", "/terminos", "/privacidad");
    private static final List<String> PRIVADAS = List.of("/app", "/historial", "/configuracion", "/admin");

    // ------------------------------------------------------------ publicas

    @Test
    void landingTieneSusSecciones() throws Exception {
        String html = html("/");
        assertThat(html).contains("id=\"inicio\"", "id=\"servicios\"", "id=\"como-funciona\"", "id=\"contacto\"",
                "id=\"cabecera\"", "/js/publico.js?v=10", "/css/tiza.css?v=10");
    }

    @Test
    void loginTieneFormularioSinAuth0NiRecordar() throws Exception {
        String html = html("/login");
        assertThat(html).contains("id=\"form-login\"", "id=\"email\"", "id=\"password\"", "/js/acceso.js?v=10");
        assertThat(html).doesNotContain("Auth0", "recordar", "Recordar");
    }

    @Test
    void registroTienePasoDeExitoConElCodigo() throws Exception {
        String html = html("/registro?plan=avanzado");
        assertThat(html).contains("id=\"form-registro\"", "id=\"paso-exito\"", "id=\"codigo-recuperacion\"",
                "id=\"codigo-guardado\"", "id=\"btn-copiar-codigo\"", "id=\"btn-continuar\"",
                "Este código es una segunda vía", "id=\"registro-correo\"", "id=\"sugerencia-email\"", "value=\"avanzado\"");
    }

    @Test
    void registroDescartaPlanInvalido() throws Exception {
        assertThat(html("/registro?plan=%3Cscript%3E")).doesNotContain("<script>").contains("name=\"plan\" value=\"\"");
    }

    @Test
    void recuperarOfreceElCorreoYElCodigo() throws Exception {
        String html = html("/recuperar");
        assertThat(html).contains("id=\"form-solicitar\"", "id=\"paso-enviado\"", "¿Tienes tu código de recuperación?",
                "id=\"form-recuperar\"", "name=\"codigo\"", "data-regla=\"codigo\"",
                "name=\"password\"", "name=\"password_confirmacion\"", "data-regla=\"confirmacion\"",
                "id=\"paso-exito\"", "id=\"codigo-recuperacion\"", "href=\"/login\"");
    }

    @Test
    void planesPublicosMuestranPreciosDeLaBase() throws Exception {
        String html = html("/planes");
        assertThat(html).contains("Plan Básico", "$20.000", "Plan Avanzado", "$100.000",
                "data-plan=\"basico\"", "data-plan=\"avanzado\"", "plan destacado",
                "data-autenticado=\"no\"", "las mismas funciones", "Empezar con el Plan Básico");
        assertThat(html).doesNotContain("Volver a mis consultas", "Adjuntos", "Base de conocimiento");
        assertThat(html.indexOf("Plan Básico")).isLessThan(html.indexOf("Plan Avanzado"));
    }

    @Test
    void legalesResponden() throws Exception {
        assertThat(html("/terminos")).contains("Términos y condiciones", "motor simulado");
        assertThat(html("/privacidad")).contains("Política de privacidad", "no es cifrado extremo a extremo")
                .doesNotContain("se reemplazan por marcadores");
    }

    // ------------------------------------------------------------ privadas

    @Test
    void privadasRedirigenAlLoginConLaRutaCodificada() throws Exception {
        for (String ruta : PRIVADAS) {
            mvc.perform(get(URI.create(ruta))).andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login?siguiente=%2F" + ruta.substring(1)));
        }
        mvc.perform(get(URI.create("/app?caso=3"))).andExpect(redirectedUrl("/login?siguiente=%2Fapp%3Fcaso%3D3"));
        mvc.perform(get(URI.create("/pagos/resultado?id=ab-12")))
                .andExpect(redirectedUrl("/login?siguiente=%2Fpagos%2Fresultado%3Fid%3Dab-12"));
    }

    @Test
    void conUsuarioSeRenderizanLasPrivadas() throws Exception {
        iniciarSesionComo("Ana Pérez", "basico");
        assertThat(html("/app")).contains("id=\"form-consulta\"", "id=\"btn-usuario\"", "Ana Pérez", "AP",
                "En esta entrega las respuestas son simuladas", "/js/lateral.js?v=10", "/js/app.js?v=10");
        assertThat(html("/historial")).contains("id=\"tabla-historial\"", "aria-current=\"page\"");
        assertThat(html("/configuracion")).contains("id=\"form-perfil-ajustes\"", "id=\"form-password\"",
                "id=\"form-codigo\"", "value=\"rectora@colegio.edu.co\"", "2026-03-04");
        iniciarSesionComo("Ana Pérez", "admin");
        assertThat(html("/admin")).contains("id=\"kpis\"", "id=\"pestanas\"", "id=\"panel\"");
    }

    @Test
    void sinAuth0EnConfiguracion() throws Exception {
        iniciarSesionComo("Ana", "basico");
        assertThat(html("/configuracion")).doesNotContain("Auth0");
    }

    @Test
    void planesParaUsuarioPendienteOfreceVolver() throws Exception {
        iniciarSesionComo("Ana", "pendiente");
        String html = html("/planes");
        assertThat(html).contains("Activa tu plan para empezar", "Volver a mis consultas", "data-autenticado=\"si\"",
                "Elegir Plan Básico", "data-salir");
    }

    @ParameterizedTest
    @ValueSource(strings = {"basico", "avanzado", "admin"})
    void planesOfreceVolverConPlanOAdmin(String rol) throws Exception {
        iniciarSesionComo("Ana", rol);
        assertThat(html("/planes")).contains("Volver a mis consultas", "Elige el plan para tu institución");
    }

    @Test
    void resultadoDePagoMuestraElFormularioSinId() throws Exception {
        iniciarSesionComo("Ana", "pendiente");
        assertThat(html("/pagos/resultado")).contains("Id de transacción de Wompi", "name=\"id\"", "method=\"get\"");
    }

    @Test
    void loginYRegistroConSesionVanAApp() throws Exception {
        iniciarSesionComo("Ana", "basico");
        mvc.perform(get("/login")).andExpect(redirectedUrl("/app"));
        mvc.perform(get("/registro")).andExpect(redirectedUrl("/app"));
    }

    // ------------------------------------------------------------ siguiente

    @Test
    void siguienteSoloAceptaRutasInternas() throws Exception {
        assertThat(html("/login?siguiente=/planes")).contains("data-siguiente=\"/planes\"");
        assertThat(html("/login?siguiente=%2Fapp%3Fcaso%3D3")).contains("data-siguiente=\"/app?caso=3\"");
        for (String malo : List.of("//evil.com", "%2F%5Cevil.com", "https://evil.com", "evil.com", "%2Fa%5Cb")) {
            assertThat(html("/login?siguiente=" + malo)).as(malo).doesNotContain("data-siguiente=")
                    .doesNotContain("evil");
        }
    }

    // ------------------------------------------------------------ transversales

    @Test
    void todaPlantillaTraeElTokenCsrf() throws Exception {
        for (String url : PUBLICAS) {
            assertThat(html(url)).as(url).contains("name=\"csrf-token\"", "name=\"csrf-header\"");
        }
        iniciarSesionComo("Ana", "admin");
        for (String url : List.of("/app", "/historial", "/configuracion", "/admin", "/planes", "/pagos/resultado")) {
            assertThat(html(url)).as(url).contains("name=\"csrf-token\"", "name=\"csrf-header\"");
        }
    }

    @Test
    void elNombreSeEscapa() throws Exception {
        iniciarSesionComo("<script>alert(1)</script>", "basico");
        for (String url : List.of("/app", "/historial", "/configuracion")) {
            String html = html(url);
            assertThat(html).as(url).doesNotContain("<script>alert").contains("&lt;script&gt;alert(1)&lt;/script&gt;");
        }
    }

    @Test
    void ningunaPaginaTieneScriptsInline() throws Exception {
        for (String url : List.of("/", "/login", "/registro", "/recuperar", "/planes", "/terminos", "/privacidad",
                "/app", "/historial", "/configuracion", "/admin", "/pagos/resultado")) {
            String html = paginaRenderizada(url);
            assertThat(html).as(url).doesNotContainPattern("(?i)<script(?![^>]*\\ssrc=)");
            assertThat(html).as(url).doesNotContainPattern("(?i)\\son(click|load|error|submit|change)\\s*=");
        }
    }

    @Test
    void plantillaDeErrorSirveParaBoot() throws Exception {
        String html = mvc.perform(get("/error").accept(MediaType.TEXT_HTML)
                        .requestAttr("jakarta.servlet.error.status_code", 404)
                        .requestAttr("jakarta.servlet.error.request_uri", "/nada"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("estado-final", "No encontramos esta página", "Código 404");
    }
}
