package co.tizaia.usuarios;

import co.tizaia.suscripciones.ConsultaSuscripcion;
import co.tizaia.suscripciones.SuscripcionVigente;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Calcula, en cada petición, el rol efectivo y los permisos de un usuario (contrato, sección 3):
 * {@code admin} si {@code usuario.rol = 'admin'}; si no, el plan de la suscripción vigente
 * (basico o avanzado); si no, {@code pendiente}.
 *
 * <p>Solo los planes {@code basico} y {@code avanzado} dan rol: un plan con otro código (en
 * particular uno llamado "admin") nunca concede privilegios y equivale a {@code pendiente}.
 */
@Service
public class ServicioRoles {

    /** Lo único que puede hacer una cuenta suspendida por el administrador. */
    static final Set<String> PERMISOS_SUSPENDIDA = Set.of(Permisos.CUENTA_VER, Permisos.HISTORIAL_VER);

    private final ConsultaSuscripcion suscripciones;
    private final RepositorioRolPermiso matriz;

    public ServicioRoles(ConsultaSuscripcion suscripciones, RepositorioRolPermiso matriz) {
        this.suscripciones = suscripciones;
        this.matriz = matriz;
    }

    /** Foto actual de la cuenta: consulta la suscripción y la matriz de permisos. */
    public CuentaActual cuenta(Usuario usuario) {
        Optional<SuscripcionVigente> vigente = suscripciones.vigente(usuario.getId());
        String rol = rolEfectivo(usuario, vigente);
        boolean suspendida = !usuario.estaActivo();
        // Suspendida: entra y revisa su cuenta e historial, pero no consulta ni paga.
        Set<String> permisos = suspendida ? PERMISOS_SUSPENDIDA : matriz.permisosDe(rol);
        return new CuentaActual(usuario.getId(), usuario.getEmail(), usuario.getNombre(),
                usuario.getInstitucion(), usuario.getCargo(), rol, usuario.getCreado(),
                usuario.getVersionSeguridad(), permisos, vigente.orElse(null),
                usuario.tieneEmailVerificado(), suspendida);
    }

    static String rolEfectivo(Usuario usuario, Optional<SuscripcionVigente> vigente) {
        if (Roles.ADMIN.equals(usuario.getRol())) {
            return Roles.ADMIN;
        }
        return vigente.map(SuscripcionVigente::codigo)
                .filter(codigo -> Roles.BASICO.equals(codigo) || Roles.AVANZADO.equals(codigo))
                .orElse(Roles.PENDIENTE);
    }

    /** Destino tras iniciar sesión: admin, con plan vigente o pendiente de pago. */
    public static String destinoInicial(CuentaActual cuenta) {
        if (Roles.ADMIN.equals(cuenta.rol())) {
            return "/admin";
        }
        if (cuenta.suspendida()) {
            return "/app";
        }
        return Roles.PENDIENTE.equals(cuenta.rol()) ? "/planes" : "/app";
    }
}
