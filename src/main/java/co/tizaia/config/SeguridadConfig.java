package co.tizaia.config;

import co.tizaia.usuarios.FiltroCuenta;
import co.tizaia.usuarios.RepositorioUsuarios;
import co.tizaia.usuarios.ServicioRoles;
import co.tizaia.usuarios.SesionesActivas;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Seguridad web: sesión en servidor (contexto guardado en {@code HttpSession}), CSRF con token
 * en la sesión, 401/403 en JSON para la API, cabeceras de la sección 5 y reglas de acceso.
 *
 * <p>Reglas: son públicas las vistas anónimas, los estáticos, {@code POST /api/auth/{registro,
 * login,logout,recuperar,recuperar/solicitar,recuperar/correo,verificar}}, {@code GET /api/planes} y {@code POST /api/pagos/webhook}. Toda otra
 * ruta de {@code /api/**} exige sesión (denegar por defecto); los permisos finos los aplica
 * {@code @Permiso}. Las vistas privadas las decide {@code VistasControlador} (redirigen al login
 * o muestran 403), porque necesitan la plantilla de error y la ruta pedida.
 */
@Configuration
public class SeguridadConfig {

    static final String MENSAJE_401 = "Debes iniciar sesión para continuar.";
    static final String MENSAJE_CSRF = "Tu sesión cambió. Recarga la página e intenta de nuevo.";

    private static final String CSP = String.join("; ",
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

    /** Contexto de seguridad en la sesión HTTP; lo comparten la cadena y {@code Autenticar}. */
    @Bean
    SecurityContextRepository repositorioContexto() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain cadena(HttpSecurity http, SecurityContextRepository repositorioContexto,
                               RepositorioUsuarios usuarios, ServicioRoles roles, SesionesActivas sesiones,
                               Clock reloj, Environment entorno) throws Exception {
        // No es un bean: así el contenedor no lo registra además de la cadena.
        FiltroCuenta filtroCuenta = new FiltroCuenta(usuarios, roles, sesiones, reloj);
        var webhook = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/pagos/webhook");

        // El endpoint de demostracion solo existe con el perfil demo y es el unico exento de CSRF (ademas del webhook).
        RequestMatcher exentosCsrf = entorno.acceptsProfiles(Profiles.of("demo"))
                ? new OrRequestMatcher(webhook,
                        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/demo/vencer-suscripcion"))
                : webhook;

        http
                .securityContext(c -> c.securityContextRepository(repositorioContexto))
                // Sin caché de petición: no crea sesiones al redirigir (las vistas lo hacen a mano).
                .requestCache(c -> c.requestCache(new NullRequestCache()))
                // La fijación se evita a mano: Autenticar invalida la sesión previa y crea otra.
                .sessionManagement(s -> s.sessionFixation(f -> f.none()))
                .csrf(c -> c
                        .csrfTokenRepository(new HttpSessionCsrfTokenRepository())
                        // Con máscara XOR: el token del meta (enmascarado) también vale por cabecera.
                        .csrfTokenRequestHandler(new XorCsrfTokenRequestAttributeHandler())
                        .ignoringRequestMatchers(exentosCsrf))
                .headers(h -> h
                        .contentSecurityPolicy(c -> c.policyDirectives(CSP))
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .frameOptions(f -> f.deny())
                        // Cache-Control lo decide cacheControlSegunRuta: los estáticos sí se cachean.
                        .cacheControl(c -> c.disable())
                        .addHeaderWriter(cacheControlSegunRuta()))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(entradaNoAutenticada())
                        .accessDeniedHandler(accesoDenegado()))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.GET, "/", "/login", "/registro", "/recuperar", "/planes",
                                "/terminos", "/privacidad", "/verificar", "/recuperar/nueva").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/css/**", "/js/**", "/img/**", "/favicon.ico").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/registro", "/api/auth/login",
                                "/api/auth/logout", "/api/auth/recuperar", "/api/auth/recuperar/solicitar",
                                "/api/auth/recuperar/correo", "/api/auth/verificar").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/planes").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/pagos/webhook").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        // Vistas privadas y rutas desconocidas: las resuelve el controlador (o 404).
                        .anyRequest().permitAll())
                .addFilterAfter(filtroCuenta, SecurityContextHolderFilter.class);
        return http.build();
    }

    /** Sin usuarios: evita que Boot genere una contraseña aleatoria en el log. */
    @Bean
    UserDetailsService usuariosVacios() {
        return new InMemoryUserDetailsManager();
    }

    /**
     * {@code no-store} en la API y en todas las páginas dinámicas (las privadas y también las
     * anónimas, que llevan un token CSRF de su sesión); los estáticos quedan cacheables.
     */
    private static HeaderWriter cacheControlSegunRuta() {
        return (HttpServletRequest peticion, HttpServletResponse respuesta) -> {
            if (!FiltroCuenta.esEstatico(peticion.getRequestURI())) {
                respuesta.setHeader("Cache-Control", "no-store");
            }
        };
    }

    private static AuthenticationEntryPoint entradaNoAutenticada() {
        return (peticion, respuesta, ex) -> {
            if (esApi(peticion)) {
                escribirJson(respuesta, 401, MENSAJE_401);
            } else {
                String destino = peticion.getRequestURI();
                if (peticion.getQueryString() != null) {
                    destino += "?" + peticion.getQueryString();
                }
                respuesta.sendRedirect("/login?siguiente=" + URLEncoder.encode(destino, StandardCharsets.UTF_8));
            }
        };
    }

    /** Fallo CSRF (y cualquier otra denegación de Spring Security): 403 JSON con el mensaje del front. */
    private static AccessDeniedHandler accesoDenegado() {
        return (peticion, respuesta, ex) -> escribirJson(respuesta, 403, MENSAJE_CSRF);
    }

    private static boolean esApi(HttpServletRequest peticion) {
        return peticion.getRequestURI().startsWith("/api/");
    }

    private static void escribirJson(HttpServletResponse respuesta, int estado, String mensaje) throws IOException {
        respuesta.setStatus(estado);
        respuesta.setContentType(MediaType.APPLICATION_JSON_VALUE);
        respuesta.setCharacterEncoding(StandardCharsets.UTF_8.name());
        respuesta.getWriter().write("{\"error\":\"" + mensaje + "\"}");
    }
}
