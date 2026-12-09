package co.tizaia.vistas;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Set;

/**
 * Datos del usuario autenticado que las plantillas y los permisos de vista necesitan. No incluye
 * hash ni llaves.
 *
 * @param rol      rol efectivo (pendiente, basico, avanzado o admin)
 * @param permisos permisos efectivos de esta peticion (no se muestran en pantalla)
 */
public record UsuarioVista(String nombre, String email, String institucion, String cargo, String rol, Instant creado,
                           Set<String> permisos) {

    public UsuarioVista {
        permisos = permisos == null ? Set.of() : Set.copyOf(permisos);
    }

    /** Verdadero si el usuario tiene el permiso del catalogo. */
    public boolean tiene(String permiso) {
        return permisos.contains(permiso);
    }

    /** Primeras letras de las dos primeras palabras del nombre, en mayusculas ("?" si no hay nombre). */
    public String iniciales() {
        if (nombre == null || nombre.isBlank()) {
            return "?";
        }
        StringBuilder sb = new StringBuilder(2);
        int palabras = 0;
        for (String parte : nombre.trim().split("\\s+")) {
            if (palabras++ >= 2) {
                break;
            }
            sb.appendCodePoint(parte.codePointAt(0));
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    /** Fecha de alta (UTC) como AAAA-MM-DD; vacia si se desconoce. */
    public String miembroDesde() {
        return creado == null ? "" : creado.atOffset(ZoneOffset.UTC).toLocalDate().toString();
    }

    @Override
    public String toString() {
        return "UsuarioVista[rol=" + rol + ", datos=***]";
    }
}
