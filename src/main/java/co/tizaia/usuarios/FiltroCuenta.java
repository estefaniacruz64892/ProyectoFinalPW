package co.tizaia.usuarios;

import co.tizaia.cripto.LlaveAbierta;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Revalida la cuenta en CADA petición, justo después de cargar el contexto de seguridad.
 * Recarga el usuario y, si no existe, cambió su {@code version_seguridad},
 * pasaron 8 horas desde que se creó la sesión o falta la llave (ausente o cerrada), invalida la
 * sesión y sigue como anónimo. Si todo está bien, calcula el rol efectivo y los permisos y los
 * pone como autoridades: lo que quedara guardado en la sesión nunca se usa para decidir. Una
 * cuenta suspendida sigue entrando, pero {@link ServicioRoles} la deja solo en modo lectura.
 *
 * <p>No es un bean (así el contenedor no lo registra dos veces): lo crea {@code SeguridadConfig}
 * y lo inserta solo en la cadena de seguridad. Salta los recursos estáticos.
 */
public class FiltroCuenta extends OncePerRequestFilter {

    /** Máximo absoluto de vida de una sesión, además de los 30 min de inactividad del contenedor. */
    public static final Duration VIDA_MAXIMA = Duration.ofHours(8);

    private final RepositorioUsuarios usuarios;
    private final ServicioRoles roles;
    private final SesionesActivas sesiones;
    private final Clock reloj;

    public FiltroCuenta(RepositorioUsuarios usuarios, ServicioRoles roles, SesionesActivas sesiones, Clock reloj) {
        this.usuarios = usuarios;
        this.roles = roles;
        this.sesiones = sesiones;
        this.reloj = reloj;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest peticion) {
        return esEstatico(peticion.getRequestURI());
    }

    /** Recursos que sirve el contenedor sin lógica de cuenta. */
    public static boolean esEstatico(String ruta) {
        return ruta != null && (ruta.startsWith("/css/") || ruta.startsWith("/js/")
                || ruta.startsWith("/img/") || ruta.equals("/favicon.ico"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest peticion, HttpServletResponse respuesta, FilterChain cadena)
            throws ServletException, IOException {
        var autenticacion = SecurityContextHolder.getContext().getAuthentication();
        if (autenticacion != null && autenticacion.getPrincipal() instanceof UsuarioSesion principal) {
            CuentaActual cuenta = validar(peticion, principal);
            if (cuenta == null) {
                cerrarSesion(peticion);
                SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
            } else {
                peticion.setAttribute(CuentaActual.ATRIBUTO, cuenta);
                List<GrantedAuthority> autoridades = cuenta.permisos().stream()
                        .sorted()
                        .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                        .toList();
                // Contexto nuevo: nunca se reutilizan las autoridades que pudiera traer el guardado.
                SecurityContext contexto = SecurityContextHolder.createEmptyContext();
                contexto.setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, autoridades));
                SecurityContextHolder.setContext(contexto);
            }
        }
        cadena.doFilter(peticion, respuesta);
    }

    /** La cuenta con sus permisos si la sesión sigue siendo válida; {@code null} si hay que cerrarla. */
    private CuentaActual validar(HttpServletRequest peticion, UsuarioSesion principal) {
        try {
            HttpSession sesion = peticion.getSession(false);
            if (sesion == null) {
                return null;
            }
            Usuario usuario = usuarios.findById(principal.id()).orElse(null);
            if (usuario == null
                    || usuario.getVersionSeguridad() != principal.versionSeguridad()) {
                return null;
            }
            if (!(sesion.getAttribute(Autenticar.ATRIBUTO_CREADA) instanceof Instant creada)
                    || !reloj.instant().isBefore(creada.plus(VIDA_MAXIMA))) {
                return null;
            }
            if (!(sesion.getAttribute(Autenticar.ATRIBUTO_LLAVE) instanceof LlaveAbierta llave)
                    || !llave.estaAbierta()) {
                return null;
            }
            return roles.cuenta(usuario);
        } catch (IllegalStateException sesionInvalidada) {
            // La sesión se cerró en paralelo (suspensión, cambio de contraseña, expiración).
            return null;
        }
    }

    private void cerrarSesion(HttpServletRequest peticion) {
        HttpSession sesion = peticion.getSession(false);
        if (sesion != null) {
            sesiones.invalidar(sesion);
        }
    }
}
