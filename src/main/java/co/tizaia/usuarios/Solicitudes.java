package co.tizaia.usuarios;

/**
 * Cuerpos JSON de entrada de {@code /api/auth/*}. Las cadenas pueden venir nulas: las valida
 * {@link Validador}. Ninguno expone sus datos en {@code toString} (llevan contraseñas y códigos).
 * Los nombres JSON son snake_case (por ejemplo {@code password_confirmacion}).
 */
public final class Solicitudes {

    private Solicitudes() {
    }

    /**
     * {@code plan} se acepta por compatibilidad con el formulario y no se usa en este lote.
     * {@code correoConfirmado} es verdadero cuando la persona insiste en un correo que parecía mal escrito.
     */
    public record Registro(String nombre, String email, String institucion, String cargo, String password,
                           String passwordConfirmacion, Boolean aceptaTerminos, String plan,
                           Boolean correoConfirmado) {
        @Override
        public String toString() {
            return "Registro[***]";
        }
    }

    public record Login(String email, String password) {
        @Override
        public String toString() {
            return "Login[***]";
        }
    }

    public record Recuperar(String email, String codigo, String password, String passwordConfirmacion) {
        @Override
        public String toString() {
            return "Recuperar[***]";
        }
    }

    /** Token del enlace recibido por correo. */
    public record Token(String token) {
        @Override
        public String toString() {
            return "Token[***]";
        }
    }

    /** Pedir el enlace de recuperación por correo. */
    public record SolicitudEnlace(String email) {
        @Override
        public String toString() {
            return "SolicitudEnlace[***]";
        }
    }

    /** Contraseña nueva elegida con el enlace de recuperación. */
    public record RecuperarCorreo(String token, String password, String passwordConfirmacion) {
        @Override
        public String toString() {
            return "RecuperarCorreo[***]";
        }
    }

    /** Corregir el correo de la cuenta; exige la contraseña actual. */
    public record CambioCorreo(String email, Boolean correoConfirmado, String actual) {
        @Override
        public String toString() {
            return "CambioCorreo[***]";
        }
    }

    public record Perfil(String nombre, String institucion, String cargo) {
        @Override
        public String toString() {
            return "Perfil[***]";
        }
    }

    public record Password(String actual, String nueva, String confirmacion) {
        @Override
        public String toString() {
            return "Password[***]";
        }
    }

    public record Codigo(String actual) {
        @Override
        public String toString() {
            return "Codigo[***]";
        }
    }
}
