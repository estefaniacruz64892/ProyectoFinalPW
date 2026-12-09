package co.tizaia.usuarios;

import java.util.List;

/** Roles guardados en {@code usuario.rol}, roles efectivos y estados de cuenta. */
public final class Roles {

    /** Valor de {@code usuario.rol} para una persona corriente. */
    public static final String USUARIO = "usuario";
    /** Valor de {@code usuario.rol} y rol efectivo del administrador. */
    public static final String ADMIN = "admin";

    /** Roles efectivos que no son el administrador. */
    public static final String PENDIENTE = "pendiente";
    public static final String BASICO = "basico";
    public static final String AVANZADO = "avanzado";

    public static final String ESTADO_ACTIVO = "activo";
    public static final String ESTADO_SUSPENDIDO = "suspendido";

    /** Todos los roles efectivos, en orden de menor a mayor privilegio. */
    public static final List<String> EFECTIVOS = List.of(PENDIENTE, BASICO, AVANZADO, ADMIN);

    private Roles() {
    }
}
