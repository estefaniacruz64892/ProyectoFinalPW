package co.tizaia.usuarios;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RepositorioUsuarios extends JpaRepository<Usuario, Long> {

    /** El correo se guarda en minúsculas; quien llama lo normaliza. */
    Optional<Usuario> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByRol(String rol);

    /** Solo el id: no carga la entidad (así el bloqueo posterior lee la fila fresca). */
    @Query("select u.id from Usuario u where u.email = :email")
    Optional<Long> idPorEmail(@Param("email") String email);

    /** Bloquea la fila hasta el fin de la transacción (cambios de contraseña, código y estado). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Usuario u where u.id = :id")
    Optional<Usuario> findByIdParaActualizar(@Param("id") long id);

    /** Siguiente valor de {@code seq_usuario}. */
    @Query(value = "select nextval('seq_usuario')", nativeQuery = true)
    long siguienteId();
}
