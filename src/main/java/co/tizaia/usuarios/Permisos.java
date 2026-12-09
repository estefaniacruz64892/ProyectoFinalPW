package co.tizaia.usuarios;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Catálogo cerrado de permisos con su descripción (contrato técnico, sección 3). */
public final class Permisos {

    public static final String CUENTA_VER = "cuenta.ver";
    public static final String PAGO_REALIZAR = "pago.realizar";
    public static final String HISTORIAL_VER = "historial.ver";
    public static final String CONSULTA_CREAR = "consulta.crear";
    public static final String ADMIN_RESUMEN = "admin.resumen";
    public static final String ADMIN_USUARIOS = "admin.usuarios";
    public static final String ADMIN_PERMISOS = "admin.permisos";
    public static final String ADMIN_PLANES = "admin.planes";
    public static final String ADMIN_EVENTOS = "admin.eventos";

    /** Prefijo de los permisos que solo puede tener el rol admin. */
    public static final String PREFIJO_ADMIN = "admin.";

    private static final Map<String, String> CATALOGO;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(CUENTA_VER, "Ver y editar la cuenta propia");
        m.put(PAGO_REALIZAR, "Pagar o renovar un plan");
        m.put(HISTORIAL_VER, "Ver el historial propio");
        m.put(CONSULTA_CREAR, "Crear consultas");
        m.put(ADMIN_RESUMEN, "Ver el resumen de administración");
        m.put(ADMIN_USUARIOS, "Gestionar usuarios");
        m.put(ADMIN_PERMISOS, "Gestionar roles y permisos");
        m.put(ADMIN_PLANES, "Gestionar planes");
        m.put(ADMIN_EVENTOS, "Ver el registro de eventos");
        CATALOGO = Collections.unmodifiableMap(m);
    }

    private Permisos() {
    }

    /** Código y descripción de cada permiso, en orden estable e inmutable. */
    public static Map<String, String> catalogo() {
        return CATALOGO;
    }

    public static boolean existe(String codigo) {
        return codigo != null && CATALOGO.containsKey(codigo);
    }

    public static boolean esDeAdmin(String codigo) {
        return codigo != null && codigo.startsWith(PREFIJO_ADMIN);
    }
}
