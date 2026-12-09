package co.tizaia.usuarios;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Exige permisos para ejecutar un endpoint de {@code /api/**}. Va en el método o en la clase
 * (el método manda). Si falta alguno: 402 cuando el rol efectivo es {@code pendiente} y el
 * permiso es {@code consulta.crear}; en otro caso 403 con {@code permisos_faltantes} y evento
 * {@code acceso.denegado}. Lo aplica {@link InterceptorPermisos}.
 *
 * <p>Los endpoints sin esta anotación solo exigen sesión (toda ruta de {@code /api/**} no
 * declarada pública la exige en {@code SeguridadConfig}).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Permiso {

    /** Permisos del catálogo que se exigen todos a la vez. */
    String[] value();
}
