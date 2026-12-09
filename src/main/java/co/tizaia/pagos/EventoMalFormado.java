package co.tizaia.pagos;

/**
 * El cuerpo de un evento no es JSON, no es un objeto o (con la firma ya válida) le faltan datos
 * de la transacción. El mensaje es fijo y nunca incluye el contenido recibido.
 */
public class EventoMalFormado extends RuntimeException {

    public EventoMalFormado(String mensaje) {
        super(mensaje, null, false, false);
    }
}
