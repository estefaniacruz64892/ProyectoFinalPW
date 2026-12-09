package co.tizaia.pagos;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RepositorioPagos extends JpaRepository<Pago, Long> {

    /**
     * El pago de esa referencia con bloqueo de fila hasta el fin de la transacción: serializa el
     * retorno, el webhook y los reintentos. Orden de bloqueos: pago, luego usuario, luego suscripción.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Pago p where p.referencia = :referencia")
    Optional<Pago> findByReferenciaParaActualizar(@Param("referencia") String referencia);

    /** El pago que fue aprobado con esa transacción (la columna solo se fija al aprobar). */
    Optional<Pago> findByTransaccion(String transaccion);

    Optional<Pago> findByTransaccionAndUsuarioIdAndEstado(String transaccion, long usuarioId, String estado);
}
