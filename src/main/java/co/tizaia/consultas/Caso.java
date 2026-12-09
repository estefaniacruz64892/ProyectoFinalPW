package co.tizaia.consultas;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.DynamicUpdate;
import org.springframework.data.domain.Persistable;

/**
 * Una consulta (caso) de un usuario. El título solo existe cifrado. El id viene de
 * {@code seq_caso} y se asigna ANTES de cifrar, porque el AAD del título incluye ese id.
 */
@Entity
@DynamicUpdate
@Table(name = "caso")
public class Caso implements Persistable<Long> {

    @Id
    private Long id;

    @Column(name = "usuario_id", nullable = false, updatable = false)
    private Long usuarioId;

    @Column(name = "titulo_iv", nullable = false)
    private byte[] tituloIv;

    @Column(name = "titulo_cifrado", nullable = false)
    private byte[] tituloCifrado;

    @Column(nullable = false, updatable = false)
    private Instant creado;

    @Column(nullable = false)
    private Instant actualizado;

    @Transient
    private boolean nuevo = true;

    protected Caso() {
        // Requerido por JPA.
    }

    public Caso(long id, long usuarioId, byte[] tituloIv, byte[] tituloCifrado, Instant ahora) {
        this.id = id;
        this.usuarioId = usuarioId;
        this.tituloIv = Objects.requireNonNull(tituloIv, "tituloIv").clone();
        this.tituloCifrado = Objects.requireNonNull(tituloCifrado, "tituloCifrado").clone();
        this.creado = Objects.requireNonNull(ahora, "ahora");
        this.actualizado = ahora;
    }

    @Override
    public Long getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return nuevo;
    }

    @PostLoad
    @PostPersist
    void marcarPersistido() {
        this.nuevo = false;
    }

    public long getUsuarioId() {
        return usuarioId;
    }

    public byte[] getTituloIv() {
        return tituloIv.clone();
    }

    public byte[] getTituloCifrado() {
        return tituloCifrado.clone();
    }

    public Instant getCreado() {
        return creado;
    }

    public Instant getActualizado() {
        return actualizado;
    }

    public void cambiarTitulo(byte[] iv, byte[] cifrado) {
        this.tituloIv = Objects.requireNonNull(iv, "iv").clone();
        this.tituloCifrado = Objects.requireNonNull(cifrado, "cifrado").clone();
    }

    public void tocar(Instant ahora) {
        this.actualizado = Objects.requireNonNull(ahora, "ahora");
    }

    @Override
    public String toString() {
        return "Caso[id=" + id + "]";
    }
}
