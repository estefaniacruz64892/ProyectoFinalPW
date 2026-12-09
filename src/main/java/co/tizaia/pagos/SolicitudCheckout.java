package co.tizaia.pagos;

/**
 * Lo que la pasarela necesita para armar el checkout. El servidor fija todos los valores.
 *
 * @param referencia    referencia única del pago ({@code TZ-} y 128 bits aleatorios en hexadecimal)
 * @param montoCentavos monto en centavos de {@code moneda}
 * @param moneda        código ISO de la moneda (COP)
 * @param urlRetorno    dirección a la que la pasarela devuelve al usuario
 */
public record SolicitudCheckout(String referencia, long montoCentavos, String moneda, String urlRetorno) {
}
