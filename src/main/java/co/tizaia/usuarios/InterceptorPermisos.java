package co.tizaia.usuarios;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Aplica {@link Permiso} a los controladores de {@code /api/**} (contrato técnico, sección 3).
 * Compara con las autoridades de la petición, que {@link FiltroCuenta} recalculó desde la base:
 * <ul>
 *   <li>sin sesión: 401;</li>
 *   <li>falta {@code consulta.crear} y el rol efectivo es {@code pendiente}: 402, sin evento;</li>
 *   <li>cualquier otra falta: 403 con {@code permisos_faltantes} y evento {@code acceso.denegado}.</li>
 * </ul>
 * Lanza {@link ErrorNegocio} y deja que {@code ManejadorErrores} arme el JSON.
 */
@Component
public class InterceptorPermisos implements HandlerInterceptor {

    static final String MENSAJE_402 = "Necesitas un plan activo para hacer consultas.";
    static final String MENSAJE_403 = "No tienes permiso para realizar esta acción.";

    private final ServicioAuditoria auditoria;

    public InterceptorPermisos(ServicioAuditoria auditoria) {
        this.auditoria = auditoria;
    }

    @Override
    public boolean preHandle(HttpServletRequest peticion, HttpServletResponse respuesta, Object manejador) {
        if (!(manejador instanceof HandlerMethod metodo)) {
            return true;
        }
        Permiso requisito = AnnotatedElementUtils.findMergedAnnotation(metodo.getMethod(), Permiso.class);
        if (requisito == null) {
            requisito = AnnotatedElementUtils.findMergedAnnotation(metodo.getBeanType(), Permiso.class);
        }
        if (requisito == null) {
            return true;
        }
        Authentication autenticacion = SecurityContextHolder.getContext().getAuthentication();
        if (autenticacion == null || !autenticacion.isAuthenticated()
                || autenticacion instanceof AnonymousAuthenticationToken) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, ServicioCuentas.MENSAJE_SIN_SESION);
        }
        Set<String> concedidos = autenticacion.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        List<String> faltantes = Arrays.stream(requisito.value())
                .filter(p -> !concedidos.contains(p))
                .toList();
        if (faltantes.isEmpty()) {
            return true;
        }
        CuentaActual cuenta = CuentaActual.desde(peticion);
        if (cuenta != null && Roles.PENDIENTE.equals(cuenta.rol()) && faltantes.contains(Permisos.CONSULTA_CREAR)) {
            throw new ErrorNegocio(HttpStatus.PAYMENT_REQUIRED, MENSAJE_402);
        }
        auditoria.registrar(TipoEvento.ACCESO_DENEGADO, cuenta == null ? null : cuenta.id(),
                cuenta == null ? null : cuenta.email(), ServicioAuditoria.ipDe(peticion),
                "Permisos faltantes: " + String.join(", ", faltantes) + " en "
                        + peticion.getMethod() + " " + peticion.getRequestURI());
        throw new ErrorNegocio(HttpStatus.FORBIDDEN, MENSAJE_403, null, faltantes);
    }
}
