package co.tizaia.pagos;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Rastro de una confirmación (tabla {@code evento_pago}): los webhooks llevan el checksum (único, así un
 * duplicado no tiene efecto); los retornos lo llevan nulo y solo se guardan cuando cambia el estado.
 * Las filas se insertan con {@link RepositorioEventosPago#insertarSiNoExiste}; la entidad es de lectura.
 */
@Entity
@Table(name = "evento_pago")
public class EventoPago {

    public static final String WEBHOOK = "webhook";
    public static final String RETORNO = "retorno";

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "gen_evento_pago")
    @SequenceGenerator(name = "gen_evento_pago", sequenceName = "seq_evento_pago", allocationSize = 1)
    private Long id;

    @Column(name = "pago_id")
    private Long pagoId;

    @Column(nullable = false, length = 16)
    private String origen;

    @Column(length = 128)
    private String checksum;

    @Column(nullable = false, length = 64)
    private String transaccion;

    @Column(name = "estado_pasarela", nullable = false, length = 32)
    private String estadoPasarela;

    @Column(nullable = false)
    private Instant creado;

    protected EventoPago() {
        // Requerido por JPA.
    }

    public Long getId() {
        return id;
    }

    public Long getPagoId() {
        return pagoId;
    }

    public String getOrigen() {
        return origen;
    }

    public String getChecksum() {
        return checksum;
    }

    public String getTransaccion() {
        return transaccion;
    }

    public String getEstadoPasarela() {
        return estadoPasarela;
    }

    public Instant getCreado() {
        return creado;
    }
}
