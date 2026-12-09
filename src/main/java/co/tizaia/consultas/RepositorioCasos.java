package co.tizaia.consultas;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Casos de un usuario: TODA consulta lleva {@code usuario_id}; ajeno e inexistente son lo mismo. */
public interface RepositorioCasos extends JpaRepository<Caso, Long> {

    @Query("select c from Caso c where c.usuarioId = :usuario order by c.actualizado desc, c.id desc")
    List<Caso> listar(@Param("usuario") long usuario);

    @Query("select c from Caso c where c.id = :id and c.usuarioId = :usuario")
    Optional<Caso> buscar(@Param("id") long id, @Param("usuario") long usuario);

    /** Bloquea la fila del caso hasta el fin de la transacción (escrituras ordenadas). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Caso c where c.id = :id and c.usuarioId = :usuario")
    Optional<Caso> buscarParaActualizar(@Param("id") long id, @Param("usuario") long usuario);

    /** Borra el caso; los mensajes caen por {@code ON DELETE CASCADE}. */
    @Modifying
    @Query("delete from Caso c where c.id = :id and c.usuarioId = :usuario")
    int eliminar(@Param("id") long id, @Param("usuario") long usuario);

    /** Siguiente valor de {@code seq_caso}. */
    @Query(value = "select nextval('seq_caso')", nativeQuery = true)
    long siguienteId();
}
