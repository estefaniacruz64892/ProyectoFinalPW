package co.tizaia.config;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Error esperado de la logica de negocio que se traduce a una respuesta HTTP
 * {@code {"error": "...", "campos": {...}?, "permisos_faltantes": [...]?}}.
 */
public class ErrorNegocio extends RuntimeException {

    private final HttpStatus status;
    private final Map<String, String> campos;
    private final List<String> permisosFaltantes;
    private final String sugerencia;

    public ErrorNegocio(HttpStatus status, String mensaje) {
        this(status, mensaje, null, null);
    }

    public ErrorNegocio(HttpStatus status, String mensaje, Map<String, String> campos) {
        this(status, mensaje, campos, null);
    }

    public ErrorNegocio(HttpStatus status, String mensaje, Map<String, String> campos,
                        List<String> permisosFaltantes) {
        this(status, mensaje, campos, permisosFaltantes, (String) null);
    }

    /** Error de validacion que ademas propone un valor corregido (por ejemplo, un correo mal escrito). */
    public static ErrorNegocio conSugerencia(HttpStatus status, String mensaje, Map<String, String> campos,
                                             String sugerencia) {
        return new ErrorNegocio(status, mensaje, campos, null, sugerencia);
    }

    private ErrorNegocio(HttpStatus status, String mensaje, Map<String, String> campos,
                         List<String> permisosFaltantes, String sugerencia) {
        // Sin traza: son errores de flujo normal y no deben costar ni filtrar informacion.
        super(mensaje, null, false, false);
        this.sugerencia = sugerencia;
        this.status = status;
        this.campos = campos == null ? null : Map.copyOf(campos);
        this.permisosFaltantes = permisosFaltantes == null ? null : List.copyOf(permisosFaltantes);
    }

    public HttpStatus status() {
        return status;
    }

    public String mensaje() {
        return getMessage();
    }

    public Map<String, String> campos() {
        return campos;
    }

    /** Valor sugerido para corregir la entrada, o {@code null}. */
    public String sugerencia() {
        return sugerencia;
    }

    public List<String> permisosFaltantes() {
        return permisosFaltantes;
    }
}
