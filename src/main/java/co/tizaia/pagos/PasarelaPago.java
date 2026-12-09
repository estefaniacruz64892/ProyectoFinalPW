package co.tizaia.pagos;

import java.util.Optional;

/** Puerta hacia la pasarela de pagos: arma el checkout, consulta transacciones y verifica eventos. */
public interface PasarelaPago {

    /** Verdadero si hay llaves y direcciones válidas (solo sandbox) para cobrar y consultar. */
    boolean configurada();

    /** Verdadero si hay secreto de eventos y el ambiente de las llaves es el permitido. */
    boolean eventosConfigurados();

    /**
     * Dirección del checkout alojado, con los parámetros codificados y la firma de integridad.
     *
     * @throws IllegalStateException si la pasarela no está configurada
     */
    String urlCheckout(SolicitudCheckout solicitud);

    /** Consulta una transacción; nunca lanza por fallos de red. */
    ResultadoConsulta consultar(String transaccionId);

    /**
     * Verifica la firma de un evento.
     *
     * @return vacío si la firma, el ambiente o las propiedades firmadas no son válidos
     * @throws EventoMalFormado si el cuerpo no es un JSON objeto o, con firma válida, no trae la transacción
     */
    Optional<EventoVerificado> verificarEvento(byte[] cuerpo);
}
