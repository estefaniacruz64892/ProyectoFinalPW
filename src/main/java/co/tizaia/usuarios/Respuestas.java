package co.tizaia.usuarios;

import co.tizaia.suscripciones.SuscripcionVigente;
import java.util.List;

/** Cuerpos JSON de salida de {@code /api/auth/*} (snake_case por la configuración de Jackson). */
public final class Respuestas {

    private Respuestas() {
    }

    public record Siguiente(String siguiente) {
    }

    /** Registro y recuperación: el código de recuperación se muestra una sola vez. */
    public record ConCodigo(String siguiente, String codigoRecuperacion) {
        @Override
        public String toString() {
            return "ConCodigo[***]";
        }
    }

    public record SoloCodigo(String codigoRecuperacion) {
        @Override
        public String toString() {
            return "SoloCodigo[***]";
        }
    }

    public record Ok(boolean ok) {
    }

    /** Respuesta con un texto para mostrar a la persona. */
    public record Mensaje(String mensaje) {
    }

    /** {@code suscripcion} es {@code null} si no hay una vigente. */
    public record Yo(long id, String nombre, String email, String institucion, String cargo, String rol,
                     List<String> permisos, SuscripcionVigente suscripcion, boolean emailVerificado,
                     boolean suspendida) {
    }
}
