package co.tizaia.usuarios;

import co.tizaia.cripto.LlaveAbierta;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

/**
 * Abre la sesión de un usuario ya verificado (login y registro). Siempre invalida la sesión
 * previa, si existe, y crea una nueva: evita la fijación de sesión y que una cuenta herede
 * (o mezcle) los datos de otra; además el token CSRF queda rotado, porque vive en la sesión.
 *
 * <p>En la sesión guarda: el contexto de seguridad con el principal {@link UsuarioSesion} (sin
 * autoridades: se recalculan en cada petición), el instante de creación (para el máximo de 8 h),
 * la {@link LlaveAbierta} y el registro en {@link SesionesActivas}.
 */
@Component
public class Autenticar {

    /** Atributo de sesión con la DEK abierta. */
    public static final String ATRIBUTO_LLAVE = "LlaveAbierta";
    /** Atributo de sesión con el {@code Instant} de creación, tomado del reloj inyectado. */
    public static final String ATRIBUTO_CREADA = "tiza.sesion.creada";

    private final SesionesActivas sesiones;
    private final SecurityContextRepository repositorio;
    private final Clock reloj;

    public Autenticar(SesionesActivas sesiones, SecurityContextRepository repositorio, Clock reloj) {
        this.sesiones = sesiones;
        this.repositorio = repositorio;
        this.reloj = reloj;
    }

    /**
     * Inicia la sesión. La sesión nueva se queda con la DEK; si algo falla, la DEK se cierra y
     * no queda ninguna sesión a medias.
     */
    public void iniciar(HttpServletRequest peticion, HttpServletResponse respuesta, long usuarioId,
                        int versionSeguridad, LlaveAbierta dek) {
        Objects.requireNonNull(dek, "dek");
        try {
            HttpSession previa = peticion.getSession(false);
            if (previa != null) {
                sesiones.invalidar(previa);
            }
            HttpSession nueva = peticion.getSession(true);
            nueva.setAttribute(ATRIBUTO_CREADA, reloj.instant());
            nueva.setAttribute(ATRIBUTO_LLAVE, dek);
            guardarContexto(peticion, respuesta, new UsuarioSesion(usuarioId, versionSeguridad));
            sesiones.registrar(usuarioId, nueva);
        } catch (RuntimeException e) {
            dek.close();
            cerrarSesionActual(peticion);
            throw e;
        }
    }

    /** Anota la nueva versión de seguridad en la sesión actual (cambio de contraseña). */
    public void actualizarVersion(HttpServletRequest peticion, HttpServletResponse respuesta, long usuarioId,
                                  int versionSeguridad) {
        guardarContexto(peticion, respuesta, new UsuarioSesion(usuarioId, versionSeguridad));
    }

    /** Cierra la sesión de la petición, borra su llave y limpia el contexto de seguridad. */
    public void cerrar(HttpServletRequest peticion) {
        cerrarSesionActual(peticion);
    }

    private void guardarContexto(HttpServletRequest peticion, HttpServletResponse respuesta, UsuarioSesion principal) {
        SecurityContext contexto = SecurityContextHolder.createEmptyContext();
        contexto.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        repositorio.saveContext(contexto, peticion, respuesta);
        SecurityContextHolder.setContext(contexto);
    }

    private void cerrarSesionActual(HttpServletRequest peticion) {
        HttpSession sesion = peticion.getSession(false);
        if (sesion != null) {
            sesiones.invalidar(sesion);
        }
        SecurityContextHolder.clearContext();
    }
}
