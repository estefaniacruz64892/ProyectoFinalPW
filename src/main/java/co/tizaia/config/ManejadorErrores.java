package co.tizaia.config;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Traduce excepciones a {@code {"error", "campos"?, "permisos_faltantes"?}}.
 * Nunca expone mensajes de excepcion, trazas ni valores recibidos. Aplica solo a
 * controladores {@code @RestController}; las vistas usan la plantilla {@code error}.
 */
@RestControllerAdvice(annotations = org.springframework.web.bind.annotation.RestController.class)
public class ManejadorErrores extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ManejadorErrores.class);

    static final String MENSAJE_INTERNO = "Ocurrió un error inesperado. Intenta de nuevo más tarde.";
    static final String MENSAJE_VALIDACION = "Revisa los datos enviados.";

    @ExceptionHandler(ErrorNegocio.class)
    public ResponseEntity<Object> negocio(ErrorNegocio ex) {
        ResponseEntity<Object> base = respuesta(ex.status(), ex.mensaje(), ex.campos(), ex.permisosFaltantes());
        if (ex.sugerencia() == null) {
            return base;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> cuerpo = new LinkedHashMap<>((Map<String, Object>) base.getBody());
        cuerpo.put("sugerencia", ex.sugerencia());
        return ResponseEntity.status(ex.status()).contentType(MediaType.APPLICATION_JSON).body(cuerpo);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Object> restricciones(ConstraintViolationException ex) {
        Map<String, String> campos = new LinkedHashMap<>();
        for (ConstraintViolation<?> v : ex.getConstraintViolations()) {
            String ruta = v.getPropertyPath().toString();
            String campo = ruta.substring(ruta.lastIndexOf('.') + 1);
            campos.putIfAbsent(aSnakeCase(campo), v.getMessage());
        }
        return respuesta(HttpStatus.BAD_REQUEST, MENSAJE_VALIDACION, campos, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> inesperado(Exception ex) throws Exception {
        // La seguridad de Spring decide 401/403 por su cuenta.
        if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) {
            throw ex;
        }
        // Solo la clase y el origen: el mensaje podria traer datos del usuario.
        StackTraceElement[] traza = ex.getStackTrace();
        log.error("Error no controlado: {} en {}", ex.getClass().getName(),
                traza.length > 0 ? traza[0] : "origen desconocido");
        return respuesta(HttpStatus.INTERNAL_SERVER_ERROR, MENSAJE_INTERNO, null, null);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> campos = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            campos.putIfAbsent(aSnakeCase(error.getField()), error.getDefaultMessage());
        }
        return respuesta(HttpStatus.BAD_REQUEST, MENSAJE_VALIDACION, campos, null);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return respuesta(HttpStatus.BAD_REQUEST, "El cuerpo de la solicitud no es un JSON válido.", null, null);
    }

    /** Todas las demas excepciones MVC estandar: mensaje generico segun el estado. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        return respuesta(statusCode, mensajePara(status), null, null);
    }

    private static String mensajePara(HttpStatus status) {
        if (status == null || status.is5xxServerError()) {
            return MENSAJE_INTERNO;
        }
        return switch (status) {
            case NOT_FOUND -> "Recurso no encontrado.";
            case METHOD_NOT_ALLOWED -> "Método no permitido.";
            case NOT_ACCEPTABLE -> "Formato de respuesta no disponible.";
            case UNSUPPORTED_MEDIA_TYPE -> "Tipo de contenido no soportado.";
            default -> "La solicitud no es válida.";
        };
    }

    static ResponseEntity<Object> respuesta(HttpStatusCode status, String mensaje,
            Map<String, String> campos, List<String> permisosFaltantes) {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("error", mensaje);
        if (campos != null && !campos.isEmpty()) {
            cuerpo.put("campos", campos);
        }
        if (permisosFaltantes != null && !permisosFaltantes.isEmpty()) {
            cuerpo.put("permisos_faltantes", permisosFaltantes);
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(cuerpo);
    }

    /** Los DTO usan camelCase en Java y snake_case en JSON; los campos se devuelven como en JSON. */
    static String aSnakeCase(String nombre) {
        StringBuilder sb = new StringBuilder(nombre.length() + 4);
        for (char c : nombre.toCharArray()) {
            if (Character.isUpperCase(c)) {
                sb.append('_').append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
