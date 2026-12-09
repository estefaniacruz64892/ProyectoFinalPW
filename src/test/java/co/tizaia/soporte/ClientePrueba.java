package co.tizaia.soporte;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Navegador de pruebas: conserva la sesion (como la cookie), lee el token CSRF REAL del meta de
 * una pagina y lo envia por cabecera, y usa una IP propia para que los limites de intentos de
 * una prueba no afecten a otra. Cada instancia es un "navegador" distinto.
 */
public final class ClientePrueba {

    public static final String CLAVE = "Clave-Prueba-2026";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AtomicInteger SECUENCIA = new AtomicInteger(1);
    private static final Pattern META_TOKEN = Pattern.compile("<meta name=\"csrf-token\" content=\"([^\"]+)\"");
    private static final Pattern META_CABECERA = Pattern.compile("<meta name=\"csrf-header\" content=\"([^\"]+)\"");

    private final MockMvc mvc;
    private final String ip;
    private MockHttpSession sesion;
    private MockHttpSession sesionDelToken;
    private String token;
    private String cabecera;

    public ClientePrueba(MockMvc mvc) {
        this(mvc, ipNueva());
    }

    public ClientePrueba(MockMvc mvc, String ip) {
        this.mvc = mvc;
        this.ip = ip;
    }

    /** Una IP distinta por cliente (10.x.y.z), dentro del rango privado. */
    public static String ipNueva() {
        int n = SECUENCIA.getAndIncrement();
        return "10." + ((n >> 16) & 255) + "." + ((n >> 8) & 255) + "." + (n & 255);
    }

    public static String emailUnico() {
        return "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 16) + "@colegio.edu.co";
    }

    public static JsonNode json(MvcResult resultado) {
        try {
            return JSON.readTree(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("La respuesta no es JSON", e);
        }
    }

    /** Los textos de un arreglo JSON. */
    public static List<String> textos(JsonNode arreglo) {
        List<String> salida = new ArrayList<>();
        for (JsonNode n : arreglo) {
            salida.add(n.asString());
        }
        return salida;
    }

    public static String texto(MvcResult resultado) throws Exception {
        return resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    public String ip() {
        return ip;
    }

    /** Sesion actual (puede ser {@code null}); sirve para comprobar que cambia o que se cierra. */
    public MockHttpSession sesion() {
        return sesion;
    }

    /** Hace que este cliente use la sesion indicada (por ejemplo, la de otro cliente). */
    public ClientePrueba conSesion(MockHttpSession otra) {
        this.sesion = otra;
        return this;
    }

    // ------------------------------------------------------------ peticiones

    public MvcResult get(String url) throws Exception {
        return ejecutar(MockMvcRequestBuilders.get(url));
    }

    /** POST JSON con el token CSRF real de la sesion de este cliente. */
    public MvcResult post(String url, Object cuerpo) throws Exception {
        asegurarToken();
        return ejecutar(solicitud(url, cuerpo).header(cabecera, token));
    }

    /** POST JSON sin token CSRF. */
    public MvcResult postSinCsrf(String url, Object cuerpo) throws Exception {
        return ejecutar(solicitud(url, cuerpo));
    }

    /** POST JSON con un token CSRF explicito (por ejemplo, uno de otra sesion). */
    public MvcResult postConToken(String url, Object cuerpo, String tokenExplicito) throws Exception {
        asegurarToken();
        return ejecutar(solicitud(url, cuerpo).header(cabecera, tokenExplicito));
    }

    /** PATCH JSON con el token CSRF real de la sesion de este cliente. */
    public MvcResult patch(String url, Object cuerpo) throws Exception {
        asegurarToken();
        return ejecutar(MockMvcRequestBuilders.patch(url).contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo instanceof String s ? s : JSON.writeValueAsString(cuerpo)).header(cabecera, token));
    }

    /** PATCH JSON sin token CSRF. */
    public MvcResult patchSinCsrf(String url, Object cuerpo) throws Exception {
        return ejecutar(MockMvcRequestBuilders.patch(url).contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo instanceof String s ? s : JSON.writeValueAsString(cuerpo)));
    }

    /** PUT JSON con el token CSRF real de la sesion de este cliente. */
    public MvcResult put(String url, Object cuerpo) throws Exception {
        asegurarToken();
        return ejecutar(MockMvcRequestBuilders.put(url).contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo instanceof String s ? s : JSON.writeValueAsString(cuerpo)).header(cabecera, token));
    }

    /** PUT JSON sin token CSRF. */
    public MvcResult putSinCsrf(String url, Object cuerpo) throws Exception {
        return ejecutar(MockMvcRequestBuilders.put(url).contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo instanceof String s ? s : JSON.writeValueAsString(cuerpo)));
    }

    /** DELETE con el token CSRF real de la sesion de este cliente. */
    public MvcResult delete(String url) throws Exception {
        asegurarToken();
        return ejecutar(MockMvcRequestBuilders.delete(url).header(cabecera, token));
    }

    /** DELETE sin token CSRF. */
    public MvcResult deleteSinCsrf(String url) throws Exception {
        return ejecutar(MockMvcRequestBuilders.delete(url));
    }

    public String csrf() throws Exception {
        asegurarToken();
        return token;
    }

    private MockHttpServletRequestBuilder solicitud(String url, Object cuerpo) throws Exception {
        return MockMvcRequestBuilders.post(url).contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo instanceof String s ? s : JSON.writeValueAsString(cuerpo));
    }

    private MvcResult ejecutar(MockHttpServletRequestBuilder peticion) throws Exception {
        peticion.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
        if (sesion != null) {
            peticion.session(sesion);
        }
        MvcResult resultado = mvc.perform(peticion).andReturn();
        // Como un navegador: se queda con la sesion que dejo la respuesta (nueva, la misma o ninguna).
        sesion = (MockHttpSession) resultado.getRequest().getSession(false);
        return resultado;
    }

    /** Pide una pagina con meta CSRF (la de configuracion si hay sesion; si no, el login). */
    private void asegurarToken() throws Exception {
        if (token != null && sesion != null && sesion == sesionDelToken) {
            return;
        }
        MvcResult pagina = get(sesion == null ? "/login" : "/configuracion");
        if (pagina.getResponse().getStatus() == 302) {
            // Habia una sesion anonima (creada por una pagina publica): el meta se lee del login.
            pagina = get("/login");
        }
        String html = texto(pagina);
        Matcher t = META_TOKEN.matcher(html);
        Matcher c = META_CABECERA.matcher(html);
        if (!t.find() || !c.find()) {
            throw new IllegalStateException("La pagina no trae el meta CSRF (estado " + pagina.getResponse().getStatus() + ")");
        }
        token = t.group(1);
        cabecera = c.group(1);
        sesionDelToken = sesion;
    }

    // ------------------------------------------------------------ flujos

    public static Map<String, Object> cuerpoRegistro(String email, String password) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nombre", "Ana Pérez");
        m.put("email", email);
        m.put("institucion", "Colegio San José");
        m.put("cargo", "Rectora");
        m.put("password", password);
        m.put("password_confirmacion", password);
        m.put("acepta_terminos", true);
        m.put("plan", "basico");
        return m;
    }

    public static Map<String, Object> cuerpoLogin(String email, String password) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("email", email);
        m.put("password", password);
        return m;
    }

    /** Registra una cuenta nueva y devuelve su correo y el codigo de recuperacion. */
    public Cuenta registrar() throws Exception {
        return registrar(emailUnico(), CLAVE);
    }

    public Cuenta registrar(String email, String password) throws Exception {
        MvcResult r = post("/api/auth/registro", cuerpoRegistro(email, password));
        if (r.getResponse().getStatus() != 201) {
            throw new IllegalStateException("Registro fallido: " + r.getResponse().getStatus() + " " + texto(r));
        }
        return new Cuenta(email, password, json(r).get("codigo_recuperacion").asString());
    }

    public MvcResult login(String email, String password) throws Exception {
        return post("/api/auth/login", cuerpoLogin(email, password));
    }

    public MvcResult logout() throws Exception {
        return post("/api/auth/logout", Map.of());
    }

    /** Correo, contrasena y codigo de recuperacion de una cuenta creada por una prueba. */
    public record Cuenta(String email, String password, String codigo) {
        @Override
        public String toString() {
            return "Cuenta[" + email + "]";
        }
    }
}
