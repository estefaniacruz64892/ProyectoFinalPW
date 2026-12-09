package co.tizaia.usuarios;

import co.tizaia.config.ErrorNegocio;
import co.tizaia.cripto.LlaveAbierta;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;

/**
 * Acceso a la cuenta y a la llave (DEK) de la petición en curso, para los controladores que ya
 * pasaron por {@link FiltroCuenta}. Sin sesión (o sin llave) responden 401.
 */
public final class SesionPeticion {

    private SesionPeticion() {
    }

    /** Cuenta autenticada de la petición; 401 si es anónima. */
    public static CuentaActual cuentaDe(HttpServletRequest peticion) {
        CuentaActual cuenta = CuentaActual.desde(peticion);
        if (cuenta == null) {
            throw sinSesion();
        }
        return cuenta;
    }

    /** DEK abierta guardada en la sesión; 401 si no hay sesión o no tiene llave. */
    public static LlaveAbierta llaveDe(HttpServletRequest peticion) {
        HttpSession sesion = peticion.getSession(false);
        if (sesion == null || !(sesion.getAttribute(Autenticar.ATRIBUTO_LLAVE) instanceof LlaveAbierta llave)) {
            throw sinSesion();
        }
        return llave;
    }

    private static ErrorNegocio sinSesion() {
        return new ErrorNegocio(HttpStatus.UNAUTHORIZED, ServicioCuentas.MENSAJE_SIN_SESION);
    }
}
