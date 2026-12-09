package co.tizaia.suscripciones;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RepositorioSuscripciones extends JpaRepository<Suscripcion, Long> {

    /**
     * La suscripción {@code ACTIVA} del usuario (vigente o ya vencida), con bloqueo de fila.
     * Debe pedirse DESPUÉS de bloquear la fila {@code usuario} (orden usuario, luego suscripción).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Suscripcion s where s.usuarioId = :usuario and s.estado = 'ACTIVA'")
    Optional<Suscripcion> findActivaParaActualizar(@Param("usuario") long usuario);
}
