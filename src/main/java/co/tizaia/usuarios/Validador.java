package co.tizaia.usuarios;

import co.tizaia.config.ErrorNegocio;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Validación manual de las entradas de acceso. Normaliza (recorta los textos; el correo en
 * minúsculas con {@link Locale#ROOT}; la contraseña NO se recorta) y, si algo falla, lanza
 * {@link ErrorNegocio} 400 con {@code campos} en snake_case, con los mismos mensajes que
 * {@code acceso.js}. Tolera cadenas nulas.
 */
public final class Validador {

    public static final int MAX_EMAIL = 254;
    public static final int MAX_NOMBRE = 120;
    public static final int MAX_INSTITUCION = 160;
    public static final int MAX_CARGO = 80;
    public static final int MIN_PASSWORD = 10;
    public static final int MAX_PASSWORD_BYTES = 72;

    public static final String MENSAJE_GENERAL = "Revisa los datos enviados.";
    static final String EMAIL = "Escribe un correo válido.";
    static final String NOMBRE = "Escribe tu nombre completo.";
    static final String INSTITUCION = "Escribe el nombre de la institución educativa.";
    static final String CARGO = "Indica tu cargo o rol en la institución.";
    static final String PASSWORD_CORTA = "Usa al menos 10 caracteres.";
    static final String PASSWORD_LETRAS_NUMEROS = "Combina letras y números.";
    static final String PASSWORD_LARGA = "La contraseña no puede superar 72 bytes.";
    static final String CONFIRMACION = "Las contraseñas no coinciden.";
    static final String TERMINOS = "Debes aceptar los términos y la política de privacidad.";
    static final String CODIGO = "Escribe tu código de recuperación.";
    static final String PASSWORD_VACIA = "Escribe tu contraseña.";
    static final String ACTUAL = "Escribe tu contraseña actual.";
    static final String CARACTERES = "Contiene caracteres no permitidos.";
    public static final String CORREO_IGUAL = "Ese ya es el correo de tu cuenta.";

    /** Solo ASCII imprimible sin arrobas en cada parte: así {@code lower()} de PostgreSQL coincide con el de Java. */
    private static final Pattern PATRON_EMAIL =
            Pattern.compile("^[!-~&&[^@]]+@[!-~&&[^@]]+\\.[!-~&&[^@]]+$");

    private Validador() {
    }

    // ------------------------------------------------------------ entradas

    public static Solicitudes.Registro registro(Solicitudes.Registro s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String nombre = texto(s.nombre());
        String email = correo(s.email());
        String institucion = texto(s.institucion());
        String cargo = texto(s.cargo());
        String password = s.password() == null ? "" : s.password();
        String confirmacion = s.passwordConfirmacion() == null ? "" : s.passwordConfirmacion();

        textoPersona(campos, "nombre", nombre, NOMBRE, MAX_NOMBRE, "El nombre");
        emailValido(campos, email);
        String sugerencia = sugerencia(campos, email, s.correoConfirmado());
        textoPersona(campos, "institucion", institucion, INSTITUCION, MAX_INSTITUCION, "La institución");
        textoPersona(campos, "cargo", cargo, CARGO, MAX_CARGO, "El cargo");
        passwordValida(campos, "password", password);
        if (confirmacion.isEmpty() || !confirmacion.equals(password)) {
            campos.put("password_confirmacion", CONFIRMACION);
        }
        if (!Boolean.TRUE.equals(s.aceptaTerminos())) {
            campos.put("acepta_terminos", TERMINOS);
        }
        exigirSinErrores(campos, sugerencia);
        return new Solicitudes.Registro(nombre, email, institucion, cargo, password, confirmacion, true,
                s.plan(), Boolean.TRUE.equals(s.correoConfirmado()));
    }

    /** Corrección de correo: formato, posible error de escritura y contraseña actual. */
    public static Solicitudes.CambioCorreo cambioCorreo(Solicitudes.CambioCorreo s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String email = correo(s.email());
        String actual = s.actual() == null ? "" : s.actual();
        emailValido(campos, email);
        String sugerencia = sugerencia(campos, email, s.correoConfirmado());
        if (actual.isEmpty()) {
            campos.put("actual", ACTUAL);
        }
        exigirSinErrores(campos, sugerencia);
        return new Solicitudes.CambioCorreo(email, Boolean.TRUE.equals(s.correoConfirmado()), actual);
    }

    /** Pedir el enlace de recuperación: solo se valida la forma del correo. */
    public static Solicitudes.SolicitudEnlace solicitudEnlace(Solicitudes.SolicitudEnlace s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String email = correo(s.email());
        emailValido(campos, email);
        exigirSinErrores(campos);
        return new Solicitudes.SolicitudEnlace(email);
    }

    /** Contraseña nueva con el enlace: valida solo la contraseña; un token mal formado es un fallo genérico del servicio. */
    public static Solicitudes.RecuperarCorreo recuperarCorreo(Solicitudes.RecuperarCorreo s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String password = s.password() == null ? "" : s.password();
        String confirmacion = s.passwordConfirmacion() == null ? "" : s.passwordConfirmacion();
        passwordValida(campos, "password", password);
        if (confirmacion.isEmpty() || !confirmacion.equals(password)) {
            campos.put("password_confirmacion", CONFIRMACION);
        }
        exigirSinErrores(campos);
        return new Solicitudes.RecuperarCorreo(texto(s.token()), password, confirmacion);
    }

    public static Solicitudes.Token token(Solicitudes.Token s) {
        return new Solicitudes.Token(texto(s.token()));
    }

    /** En el login solo se valida la forma: no se revelan reglas de la contraseña. */
    public static Solicitudes.Login login(Solicitudes.Login s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String email = correo(s.email());
        String password = s.password() == null ? "" : s.password();
        emailValido(campos, email);
        if (password.isEmpty()) {
            campos.put("password", PASSWORD_VACIA);
        }
        exigirSinErrores(campos);
        return new Solicitudes.Login(email, password);
    }

    /**
     * Valida solo el FORMATO. Un código mal escrito no es un error de formato: es un fallo de
     * recuperación indistinguible de los demás (lo decide el servicio).
     */
    public static Solicitudes.Recuperar recuperar(Solicitudes.Recuperar s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String email = correo(s.email());
        String codigo = texto(s.codigo());
        String password = s.password() == null ? "" : s.password();
        String confirmacion = s.passwordConfirmacion() == null ? "" : s.passwordConfirmacion();
        emailValido(campos, email);
        if (codigo.isEmpty()) {
            campos.put("codigo", CODIGO);
        }
        passwordValida(campos, "password", password);
        if (confirmacion.isEmpty() || !confirmacion.equals(password)) {
            campos.put("password_confirmacion", CONFIRMACION);
        }
        exigirSinErrores(campos);
        return new Solicitudes.Recuperar(email, codigo, password, confirmacion);
    }

    public static Solicitudes.Perfil perfil(Solicitudes.Perfil s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String nombre = texto(s.nombre());
        String institucion = texto(s.institucion());
        String cargo = texto(s.cargo());
        textoPersona(campos, "nombre", nombre, NOMBRE, MAX_NOMBRE, "El nombre");
        textoPersona(campos, "institucion", institucion, INSTITUCION, MAX_INSTITUCION, "La institución");
        textoPersona(campos, "cargo", cargo, CARGO, MAX_CARGO, "El cargo");
        exigirSinErrores(campos);
        return new Solicitudes.Perfil(nombre, institucion, cargo);
    }

    public static Solicitudes.Password password(Solicitudes.Password s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String actual = s.actual() == null ? "" : s.actual();
        String nueva = s.nueva() == null ? "" : s.nueva();
        String confirmacion = s.confirmacion() == null ? "" : s.confirmacion();
        if (actual.isEmpty()) {
            campos.put("actual", ACTUAL);
        }
        passwordValida(campos, "nueva", nueva);
        if (confirmacion.isEmpty() || !confirmacion.equals(nueva)) {
            campos.put("confirmacion", CONFIRMACION);
        }
        exigirSinErrores(campos);
        return new Solicitudes.Password(actual, nueva, confirmacion);
    }

    public static Solicitudes.Codigo codigo(Solicitudes.Codigo s) {
        Map<String, String> campos = new LinkedHashMap<>();
        String actual = s.actual() == null ? "" : s.actual();
        if (actual.isEmpty()) {
            campos.put("actual", ACTUAL);
        }
        exigirSinErrores(campos);
        return new Solicitudes.Codigo(actual);
    }

    // ------------------------------------------------------------ reglas sueltas

    /**
     * Regla de contraseña: 10 o más caracteres, al menos una letra {@code [A-Za-z]} y un dígito,
     * y máximo 72 bytes en UTF-8.
     *
     * @return el mensaje de error o {@code null} si es válida
     */
    public static String errorPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD) {
            return PASSWORD_CORTA;
        }
        boolean letra = false;
        boolean digito = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                letra = true;
            } else if (c >= '0' && c <= '9') {
                digito = true;
            }
        }
        if (!letra || !digito) {
            return PASSWORD_LETRAS_NUMEROS;
        }
        if (excedeBytes(password)) {
            return PASSWORD_LARGA;
        }
        return null;
    }

    /** Verdadero si la cadena ocupa más de 72 bytes en UTF-8 (límite de BCrypt). */
    public static boolean excedeBytes(String password) {
        // Cada carácter UTF-16 ocupa a lo sumo 3 bytes: evita codificar cadenas enormes.
        if (password.length() > 3 * MAX_PASSWORD_BYTES) {
            return true;
        }
        return password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }

    /** Correo normalizado (recortado, en minúsculas) si tiene forma válida. */
    public static Optional<String> emailNormalizado(String entrada) {
        String email = correo(entrada);
        return esEmailValido(email) ? Optional.of(email) : Optional.empty();
    }

    // ------------------------------------------------------------ apoyo

    static String texto(String valor) {
        return valor == null ? "" : valor.trim();
    }

    static String correo(String valor) {
        return texto(valor).toLowerCase(Locale.ROOT);
    }

    private static boolean esEmailValido(String email) {
        return email.length() <= MAX_EMAIL && PATRON_EMAIL.matcher(email).matches();
    }

    private static void emailValido(Map<String, String> campos, String email) {
        if (!esEmailValido(email)) {
            campos.put("email", EMAIL);
        }
    }

    private static void passwordValida(Map<String, String> campos, String campo, String password) {
        String error = errorPassword(password);
        if (error != null) {
            campos.put(campo, error);
        }
    }

    /** Nombre, institución o cargo: al menos 2 caracteres, sin controles y dentro del máximo del esquema. */
    private static void textoPersona(Map<String, String> campos, String campo, String valor,
                                     String mensajeVacio, int maximo, String sujeto) {
        if (valor.length() < 2) {
            campos.put(campo, mensajeVacio);
        } else if (valor.length() > maximo) {
            campos.put(campo, sujeto + " no puede superar " + maximo + " caracteres.");
        } else if (tieneControl(valor)) {
            campos.put(campo, CARACTERES);
        }
    }

    private static boolean tieneControl(String valor) {
        return valor.codePoints().anyMatch(cp -> Character.isISOControl(cp)
                || cp == 0x2028 || cp == 0x2029);
    }

    /**
     * Si el correo es válido pero parece mal escrito y la persona no lo confirmó, marca el campo con
     * la pregunta y devuelve el correo sugerido; si no, {@code null}.
     */
    private static String sugerencia(Map<String, String> campos, String email, Boolean confirmado) {
        if (campos.containsKey("email") || Boolean.TRUE.equals(confirmado)) {
            return null;
        }
        Optional<String> propuesta = SugerenciaCorreo.para(email);
        propuesta.ifPresent(p -> campos.put("email", "¿Quisiste decir " + p + "?"));
        return propuesta.orElse(null);
    }

    private static void exigirSinErrores(Map<String, String> campos) {
        exigirSinErrores(campos, null);
    }

    private static void exigirSinErrores(Map<String, String> campos, String sugerencia) {
        if (!campos.isEmpty()) {
            throw sugerencia == null
                    ? new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_GENERAL, campos)
                    : ErrorNegocio.conSugerencia(HttpStatus.BAD_REQUEST, MENSAJE_GENERAL, campos, sugerencia);
        }
    }
}
