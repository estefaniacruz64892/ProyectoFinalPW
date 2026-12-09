package co.tizaia.cripto;

/**
 * Fallo de una operación criptográfica. Deliberadamente no lleva detalles ni causa
 * para no filtrar información sobre llaves, contraseñas o contenido.
 */
public class ErrorCripto extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ErrorCripto() {
        super("Falló la operación criptográfica.");
    }
}
