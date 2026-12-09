package co.tizaia.cripto;

/**
 * Solo para pruebas: ServicioLlaves con pocas iteraciones de PBKDF2. Vive en el paquete
 * {@code cripto} porque el constructor que reduce el costo no es publico en produccion.
 */
public final class LlavesRapidas {

    public static final int ITERACIONES = 1_000;

    /** Llave del servidor de pruebas: 32 bytes fijos. */
    public static LlaveServidor llaveServidorPrueba() {
        byte[] bytes = new byte[LlaveServidor.LONGITUD];
        java.util.Arrays.fill(bytes, (byte) 7);
        return new LlaveServidor(bytes);
    }

    private LlavesRapidas() {
    }

    public static ServicioLlaves crear(ServicioCripto cripto, LlaveServidor servidor) {
        return new ServicioLlaves(cripto, servidor, ITERACIONES);
    }
}
