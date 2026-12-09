package co.tizaia.pagos;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RepositorioEventosPago extends JpaRepository<EventoPago, Long> {

    /**
     * Inserta el evento; si ya existe uno con el mismo checksum no hace nada y devuelve 0 (duplicado).
     * Con checksum nulo siempre inserta (la restricción única admite varios nulos). Ante dos inserciones
     * simultáneas con el mismo checksum la segunda espera a que la primera termine.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO evento_pago (id, pago_id, origen, checksum, transaccion, estado_pasarela, creado)
            VALUES (nextval('seq_evento_pago'), CAST(:pago AS bigint), :origen, CAST(:checksum AS varchar),
                    :transaccion, :estado, :creado)
            ON CONFLICT (checksum) DO NOTHING
            """, nativeQuery = true)
    int insertarSiNoExiste(@Param("pago") Long pago, @Param("origen") String origen,
                           @Param("checksum") String checksum, @Param("transaccion") String transaccion,
                           @Param("estado") String estado, @Param("creado") Instant creado);
}
