package co.tizaia.suscripciones;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RepositorioPlanes extends JpaRepository<Plan, String> {

    /** Planes activos por precio ascendente (y código para desempatar). */
    List<Plan> findByActivoTrueOrderByPrecioCopAscCodigoAsc();

    /** Todos los planes (activos o no) por precio ascendente, para administración. */
    List<Plan> findAllByOrderByPrecioCopAscCodigoAsc();

    Optional<Plan> findByCodigoAndActivoTrue(String codigo);

    /** Bloquea la fila hasta el fin de la transacción (edición desde administración). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Plan p where p.codigo = :codigo")
    Optional<Plan> findByCodigoParaActualizar(@Param("codigo") String codigo);
}
