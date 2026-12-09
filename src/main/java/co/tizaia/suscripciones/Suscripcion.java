package co.tizaia.suscripciones;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/**
 * Periodo de suscripción de un usuario (tabla {@code suscripcion}). A lo sumo una {@code ACTIVA}
 * por usuario (índice único parcial). "Vigente" es {@code ACTIVA} con {@code vence_en} posterior
 * a ahora; el estado solo lo pone al día la tarea de vencimiento.
 */
@Entity
@Table(name = "suscripcion")
public class Suscripcion {

    public static final String ACTIVA = "ACTIVA";
    public static final String CANCELADA = "CANCELADA";

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "gen_suscripcion")
    @SequenceGenerator(name = "gen_suscripcion", sequenceName = "seq_suscripcion", allocationSize = 1)
    private Long id;

    @Column(name = "usuario_id", nullable = false, updatable = false)
    private long usuarioId;

    @Column(name = "plan_codigo", nullable = false, updatable = false, length = 32)
    private String planCodigo;

    @Column(nullable = false)
    private Instant inicio;

    @Column(name = "vence_en", nullable = false)
    private Instant venceEn;

    @Column(nullable = false, length = 16)
    private String estado;

    @Column(name = "cancelada_en")
    private Instant canceladaEn;

    protected Suscripcion() {
        // Requerido por JPA.
    }

    /** Suscripción nueva y activa. */
    public Suscripcion(long usuarioId, String planCodigo, Instant inicio, Instant venceEn) {
        this.usuarioId = usuarioId;
        this.planCodigo = Objects.requireNonNull(planCodigo, "planCodigo");
        this.inicio = Objects.requireNonNull(inicio, "inicio");
        this.venceEn = Objects.requireNonNull(venceEn, "venceEn");
        this.estado = ACTIVA;
    }

    public Long getId() {
        return id;
    }

    public long getUsuarioId() {
        return usuarioId;
    }

    public String getPlanCodigo() {
        return planCodigo;
    }

    public Instant getInicio() {
        return inicio;
    }

    public Instant getVenceEn() {
        return venceEn;
    }

    public String getEstado() {
        return estado;
    }

    public Instant getCanceladaEn() {
        return canceladaEn;
    }

    /** Extiende el periodo vigente. */
    void extender(Instant nuevoVenceEn) {
        this.venceEn = Objects.requireNonNull(nuevoVenceEn, "nuevoVenceEn");
    }

    /** Solo demostración: adelanta el inicio para respetar {@code vence_en > inicio}. */
    void ajustarInicio(Instant nuevoInicio) {
        this.inicio = Objects.requireNonNull(nuevoInicio, "nuevoInicio");
    }

    /** Cierra la suscripción (cambio de plan o vencimiento). */
    void cancelar(Instant ahora) {
        this.estado = CANCELADA;
        this.canceladaEn = Objects.requireNonNull(ahora, "ahora");
    }
}
