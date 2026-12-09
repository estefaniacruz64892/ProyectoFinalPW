package co.tizaia.consultas;

/**
 * Fallo del motor de respuestas. Su mensaje es genérico: nunca contiene la consulta, la respuesta ni
 * la llave de la API. {@code ocupado} indica saturación temporal del proveedor (429/503).
 */
public class ErrorMotor extends RuntimeException {

    private final boolean ocupado;

    public ErrorMotor(String mensaje, boolean ocupado) {
        super(mensaje, null, false, false);
        this.ocupado = ocupado;
    }

    public ErrorMotor(String mensaje, boolean ocupado, Throwable causa) {
        super(mensaje, causa, false, false);
        this.ocupado = ocupado;
    }

    public boolean ocupado() {
        return ocupado;
    }
}
