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
 * Mensaje de un caso: la pregunta del usuario ({@code user}) o la respuesta ({@code model}).
 * El texto solo existe cifrado. Su dueño es el del caso: toda lectura pasa por el join con
 * {@code caso.usuario_id}.
 */
@Entity
@DynamicUpdate
@Table(name = "mensaje")
public class Mensaje implements Persistable<Long> {

    @Id
    private Long id;

    @Column(name = "caso_id", nullable = false, updatable = false)
    private Long casoId;

    @Column(nullable = false, length = 8, updatable = false)
    private String autor;

    @Column(nullable = false)
    private byte[] iv;

    @Column(name = "texto_cifrado", nullable = false)
    private byte[] textoCifrado;

    private Short valoracion;

    @Column(nullable = false)
    private Instant creado;

    @Transient
    private boolean nuevo = true;

    protected Mensaje() {
        // Requerido por JPA.
    }

    public Mensaje(long id, long casoId, String autor, byte[] iv, byte[] textoCifrado, Instant creado) {
        this.id = id;
        this.casoId = casoId;
        this.autor = Objects.requireNonNull(autor, "autor");
        this.iv = Objects.requireNonNull(iv, "iv").clone();
        this.textoCifrado = Objects.requireNonNull(textoCifrado, "textoCifrado").clone();
        this.creado = Objects.requireNonNull(creado, "creado");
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

    public long getCasoId() {
        return casoId;
    }

    public String getAutor() {
        return autor;
    }

    public byte[] getIv() {
        return iv.clone();
    }

    public byte[] getTextoCifrado() {
        return textoCifrado.clone();
    }

    /** {@code 1}, {@code -1} o {@code null}. */
    public Short getValoracion() {
        return valoracion;
    }

    public Instant getCreado() {
        return creado;
    }

    public boolean esDelModelo() {
        return "model".equals(autor);
    }

    /** Reemplaza la respuesta (regenerar): mismo id, IV nuevo y sin valoración. */
    public void reemplazarTexto(byte[] ivNuevo, byte[] cifrado, Instant ahora) {
        this.iv = Objects.requireNonNull(ivNuevo, "ivNuevo").clone();
        this.textoCifrado = Objects.requireNonNull(cifrado, "cifrado").clone();
        this.valoracion = null;
        this.creado = Objects.requireNonNull(ahora, "ahora");
    }

    public void valorar(Short nueva) {
        this.valoracion = nueva;
    }

    @Override
    public String toString() {
        return "Mensaje[id=" + id + ", autor=" + autor + "]";
    }
}
