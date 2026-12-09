package co.tizaia.consultas;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Mensajes: el dueño se comprueba siempre con un join contra {@code caso.usuario_id}. */
public interface RepositorioMensajes extends JpaRepository<Mensaje, Long> {

    /** Todos los mensajes del caso, en orden de creación. */
    @Query("select m from Mensaje m, Caso c where m.casoId = c.id and c.id = :caso and c.usuarioId = :usuario"
            + " order by m.id")
    List<Mensaje> delCaso(@Param("caso") long caso, @Param("usuario") long usuario);

    /** Los últimos mensajes del caso, del más reciente al más antiguo (el tope lo da {@code limite}). */
    @Query("select m from Mensaje m, Caso c where m.casoId = c.id and c.id = :caso and c.usuarioId = :usuario"
            + " order by m.id desc")
    List<Mensaje> ultimos(@Param("caso") long caso, @Param("usuario") long usuario, Pageable limite);

    /** Caso al que pertenece un mensaje del usuario (solo el id: no carga el mensaje). */
    @Query("select c.id from Mensaje m, Caso c where m.casoId = c.id and m.id = :id and c.usuarioId = :usuario")
    Optional<Long> casoDe(@Param("id") long id, @Param("usuario") long usuario);

    @Query("select m from Mensaje m, Caso c where m.casoId = c.id and m.id = :id and c.usuarioId = :usuario")
    Optional<Mensaje> buscar(@Param("id") long id, @Param("usuario") long usuario);

    /** Siguiente valor de {@code seq_mensaje}. */
    @Query(value = "select nextval('seq_mensaje')", nativeQuery = true)
    long siguienteId();
}
