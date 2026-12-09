package co.tizaia.pagos;

/**
 * Evento de la pasarela con la firma ya comprobada.
 *
 * @param checksum    firma del evento en minúsculas (sirve para descartar duplicados)
 * @param tipo        tipo de evento (por ejemplo {@code transaction.updated})
 * @param transaccion datos de la transacción; {@code null} si el tipo no es {@code transaction.updated}
 */
public record EventoVerificado(String checksum, String tipo, TransaccionPasarela transaccion) {

    public static final String TRANSACCION_ACTUALIZADA = "transaction.updated";
}
