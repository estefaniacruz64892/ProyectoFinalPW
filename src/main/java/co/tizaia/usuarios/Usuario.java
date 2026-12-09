package co.tizaia.usuarios;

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
 * Cuenta de usuario. El identificador viene de {@code seq_usuario} y se asigna antes de
 * insertar (hace falta para atar la DEK a su dueño). No expone el hash en {@code toString}.
 */
@Entity
@DynamicUpdate
@Table(name = "usuario")
public class Usuario implements Persistable<Long> {

    @Id
    private Long id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(nullable = false, length = 120)
    private String nombre;

    @Column(nullable = false, length = 160)
    private String institucion;

    @Column(nullable = false, length = 80)
    private String cargo;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 16)
    private String rol;

    @Column(nullable = false, length = 16)
    private String estado;

    @Column(name = "version_seguridad", nullable = false)
    private int versionSeguridad;

    @Column(nullable = false)
    private Instant creado;

    /** Instante en que se confirmó el correo; {@code null} mientras no se haya confirmado. */
    @Column(name = "email_verificado")
    private Instant emailVerificado;

    @Transient
    private boolean nuevo = true;

    protected Usuario() {
        // Requerido por JPA.
    }

    /** Cuenta nueva y activa; {@code email} ya normalizado (minúsculas). */
    public Usuario(long id, String email, String nombre, String institucion, String cargo,
                   String passwordHash, String rol, Instant creado) {
        this.id = id;
        this.email = Objects.requireNonNull(email, "email");
        this.nombre = Objects.requireNonNull(nombre, "nombre");
        this.institucion = Objects.requireNonNull(institucion, "institucion");
        this.cargo = Objects.requireNonNull(cargo, "cargo");
        this.passwordHash = Objects.requireNonNull(passwordHash, "passwordHash");
        this.rol = Objects.requireNonNull(rol, "rol");
        this.estado = Roles.ESTADO_ACTIVO;
        this.versionSeguridad = 0;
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

    public String getEmail() {
        return email;
    }

    public String getNombre() {
        return nombre;
    }

    public String getInstitucion() {
        return institucion;
    }

    public String getCargo() {
        return cargo;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    /** Rol guardado ({@code usuario} o {@code admin}); el rol efectivo lo calcula {@code ServicioRoles}. */
    public String getRol() {
        return rol;
    }

    public String getEstado() {
        return estado;
    }

    public boolean estaActivo() {
        return Roles.ESTADO_ACTIVO.equals(estado);
    }

    public int getVersionSeguridad() {
        return versionSeguridad;
    }

    public Instant getCreado() {
        return creado;
    }

    public Instant getEmailVerificado() {
        return emailVerificado;
    }

    public boolean tieneEmailVerificado() {
        return emailVerificado != null;
    }

    /** Marca el correo actual como confirmado. */
    public void marcarEmailVerificado(Instant ahora) {
        this.emailVerificado = Objects.requireNonNull(ahora, "ahora");
    }

    /**
     * Cambia el correo (ya normalizado) y lo deja sin confirmar. No sube la versión de seguridad:
     * las sesiones abiertas siguen valiendo.
     */
    public void cambiarEmail(String nuevoEmail) {
        this.email = Objects.requireNonNull(nuevoEmail, "nuevoEmail");
        this.emailVerificado = null;
    }

    /** Edita los datos del perfil (ya validados y normalizados). */
    public void actualizarPerfil(String nombre, String institucion, String cargo) {
        this.nombre = Objects.requireNonNull(nombre, "nombre");
        this.institucion = Objects.requireNonNull(institucion, "institucion");
        this.cargo = Objects.requireNonNull(cargo, "cargo");
    }

    /**
     * Cambia el estado de la cuenta (activo o suspendido) e invalida las sesiones existentes
     * (versión + 1). Quien llama comprueba antes que el estado realmente cambia.
     */
    public void cambiarEstado(String nuevoEstado) {
        if (!Roles.ESTADO_ACTIVO.equals(nuevoEstado) && !Roles.ESTADO_SUSPENDIDO.equals(nuevoEstado)) {
            throw new IllegalArgumentException("Estado desconocido");
        }
        this.estado = nuevoEstado;
        this.versionSeguridad++;
    }

    /** Cambia el hash de la contraseña e invalida las sesiones existentes (versión + 1). */
    public void cambiarPasswordHash(String nuevoHash) {
        this.passwordHash = Objects.requireNonNull(nuevoHash, "nuevoHash");
        this.versionSeguridad++;
    }

    @Override
    public String toString() {
        return "Usuario[id=" + id + ", datos=***]";
    }
}
