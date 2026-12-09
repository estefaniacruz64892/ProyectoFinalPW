package co.tizaia.pagos;

/** Resultado de consultar una transacción: encontrada, no encontrada o pasarela no disponible. */
public sealed interface ResultadoConsulta {

    /** La pasarela conoce la transacción. */
    record Encontrada(TransaccionPasarela transaccion) implements ResultadoConsulta {
    }

    /** La pasarela respondió que la transacción no existe. */
    record NoEncontrada() implements ResultadoConsulta {
    }

    /** Fallo de red, tiempo agotado, respuesta inválida o demasiado grande, o pasarela sin configurar. */
    record NoDisponible() implements ResultadoConsulta {
    }

    ResultadoConsulta NO_ENCONTRADA = new NoEncontrada();
    ResultadoConsulta NO_DISPONIBLE = new NoDisponible();
}
