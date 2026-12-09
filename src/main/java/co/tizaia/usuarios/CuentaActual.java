package co.tizaia.usuarios;

import co.tizaia.suscripciones.SuscripcionVigente;
import jakarta.servlet.ServletRequest;
import java.time.Instant;
import java.util.Set;

/**
 * Foto de la cuenta autenticada, calculada UNA vez por petición por {@link FiltroCuenta} y
 * guardada como atributo de la petición: datos, rol efectivo, permisos y suscripción vigente.
 * Es la única fuente de permisos; nada guardado en la sesión se usa para decidir accesos.
 *
 * @param rol         rol efectivo: admin, basico, avanzado o pendiente
 * @param suscripcion suscripción vigente o {@code null}
 * @param emailVerificado si la persona ya confirmó su correo
 * @param suspendida  si el administrador la suspendió (solo lectura)
 */
public record CuentaActual(long id, String email, String nombre, String institucion, String cargo,
                           String rol, Instant creado, int versionSeguridad, Set<String> permisos,
                           SuscripcionVigente suscripcion, boolean emailVerificado, boolean suspendida) {

    /** Nombre del atributo de la petición. */
    public static final String ATRIBUTO = CuentaActual.class.getName();

    public CuentaActual {
        permisos = Set.copyOf(permisos);
    }

    /** Cuenta de la petición en curso, o {@code null} si es anónima. */
    public static CuentaActual desde(ServletRequest peticion) {
        return peticion.getAttribute(ATRIBUTO) instanceof CuentaActual c ? c : null;
    }

    public boolean tiene(String permiso) {
        return permisos.contains(permiso);
    }

    @Override
    public String toString() {
        return "CuentaActual[id=" + id + ", rol=" + rol + ", datos=***]";
    }
}
