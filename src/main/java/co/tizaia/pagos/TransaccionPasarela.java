package co.tizaia.pagos;

/**
 * Una transacción tal como la informa la pasarela (por consulta o por evento firmado).
 *
 * @param estado   estado crudo de la pasarela (por ejemplo {@code APPROVED})
 * @param ambiente {@code test} para el sandbox
 */
public record TransaccionPasarela(String id, String referencia, long montoCentavos, String moneda,
                                  String estado, String ambiente) {
}
