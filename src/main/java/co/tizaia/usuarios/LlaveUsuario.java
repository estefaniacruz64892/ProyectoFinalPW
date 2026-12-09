package co.tizaia.usuarios;

import co.tizaia.cripto.Cifrado;
import co.tizaia.cripto.SobreLlave;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.data.domain.Persistable;

/**
 * Los sobres de la DEK de un usuario: uno abre con la contraseña, otro (opcional) con el código
 * de recuperación y un tercero (respaldo, opcional) con la llave del servidor. La DEK nunca se guarda en claro. El código nunca se guarda, solo su sobre.
 */
@Entity
@Table(name = "llave_usuario")
public class LlaveUsuario implements Persistable<Long> {

    @Id
    @Column(name = "usuario_id")
    private Long usuarioId;

    @Column(name = "salt_password", nullable = false)
    private byte[] saltPassword;

    @Column(nullable = false)
    private int iteraciones;

    @Column(name = "iv_password", nullable = false)
    private byte[] ivPassword;

    @Column(name = "dek_password", nullable = false)
    private byte[] dekPassword;

    @Column(name = "salt_codigo")
    private byte[] saltCodigo;

    @Column(name = "iv_codigo")
    private byte[] ivCodigo;

    @Column(name = "dek_codigo")
    private byte[] dekCodigo;

    @Column(name = "iv_respaldo")
    private byte[] ivRespaldo;

    @Column(name = "dek_respaldo")
    private byte[] dekRespaldo;

    @Column(nullable = false)
    private Instant actualizado;

    @Transient
    private boolean nueva = true;

    protected LlaveUsuario() {
        // Requerido por JPA.
    }

    /** Llaves nuevas; {@code codigo} es nulo para el administrador inicial (sin código). */
    public LlaveUsuario(long usuarioId, SobreLlave password, SobreLlave codigo, Instant ahora) {
        this.usuarioId = usuarioId;
        asignarPassword(password);
        asignarCodigo(codigo);
        this.actualizado = Objects.requireNonNull(ahora, "ahora");
    }

    /** Llaves nuevas con el respaldo del servidor ({@code respaldo} puede ser nulo). */
    public LlaveUsuario(long usuarioId, SobreLlave password, SobreLlave codigo, Cifrado respaldo, Instant ahora) {
        this(usuarioId, password, codigo, ahora);
        asignarRespaldo(respaldo);
    }

    @Override
    public Long getId() {
        return usuarioId;
    }

    @Override
    public boolean isNew() {
        return nueva;
    }

    @PostLoad
    @PostPersist
    void marcarPersistida() {
        this.nueva = false;
    }

    public long getUsuarioId() {
        return usuarioId;
    }

    public Instant getActualizado() {
        return actualizado;
    }

    public SobreLlave sobrePassword() {
        return new SobreLlave(saltPassword, ivPassword, dekPassword, iteraciones);
    }

    /** Sobre del código de recuperación; vacío si el usuario no tiene código. */
    public Optional<SobreLlave> sobreCodigo() {
        if (saltCodigo == null) {
            return Optional.empty();
        }
        return Optional.of(new SobreLlave(saltCodigo, ivCodigo, dekCodigo, 0));
    }

    /** Sustituye el sobre de contraseña (cambio de contraseña o recuperación). */
    public void reemplazarSobrePassword(SobreLlave password, Instant ahora) {
        asignarPassword(password);
        this.actualizado = Objects.requireNonNull(ahora, "ahora");
    }

    /** Sustituye el sobre del código; el anterior queda inservible. */
    public void reemplazarSobreCodigo(SobreLlave codigo, Instant ahora) {
        asignarCodigo(Objects.requireNonNull(codigo, "codigo"));
        this.actualizado = Objects.requireNonNull(ahora, "ahora");
    }

    /** Respaldo de la DEK con la llave del servidor; vacío si la cuenta aún no lo tiene. */
    public Optional<Cifrado> sobreRespaldo() {
        if (ivRespaldo == null) {
            return Optional.empty();
        }
        return Optional.of(new Cifrado(ivRespaldo, dekRespaldo));
    }

    /** Crea o reemplaza el respaldo del servidor. */
    public void reemplazarRespaldo(Cifrado respaldo, Instant ahora) {
        asignarRespaldo(Objects.requireNonNull(respaldo, "respaldo"));
        this.actualizado = Objects.requireNonNull(ahora, "ahora");
    }

    private void asignarRespaldo(Cifrado c) {
        if (c == null) {
            this.ivRespaldo = null;
            this.dekRespaldo = null;
            return;
        }
        this.ivRespaldo = c.iv();
        this.dekRespaldo = c.datos();
    }

    private void asignarPassword(SobreLlave s) {
        Objects.requireNonNull(s, "password");
        if (s.iteraciones() <= 0) {
            throw new IllegalArgumentException("El sobre de contraseña necesita iteraciones.");
        }
        this.saltPassword = s.salt();
        this.iteraciones = s.iteraciones();
        this.ivPassword = s.iv();
        this.dekPassword = s.dekCifrada();
    }

    private void asignarCodigo(SobreLlave s) {
        if (s == null) {
            this.saltCodigo = null;
            this.ivCodigo = null;
            this.dekCodigo = null;
            return;
        }
        this.saltCodigo = s.salt();
        this.ivCodigo = s.iv();
        this.dekCodigo = s.dekCifrada();
    }

    @Override
    public String toString() {
        return "LlaveUsuario[usuario=" + usuarioId + ", protegida]";
    }
}
