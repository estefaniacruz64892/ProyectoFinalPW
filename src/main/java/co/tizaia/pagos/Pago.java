package co.tizaia.pagos;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Intento de pago de un plan (tabla {@code pago}). La referencia es única e impredecible
 * ({@code TZ-} y 128 bits aleatorios); la transacción de la pasarela se fija SOLO al aprobar, así un
 * segundo intento aprobado con la misma referencia después de un rechazo puede registrarse.
 * Estados: {@code pendiente}, {@code aprobado} (terminal) y {@code rechazado} (admite un aprobado posterior).
 */
@Entity
@Table(name = "pago")
public class Pago {

    public static final String PENDIENTE = "pendiente";
    public static final String APROBADO = "aprobado";
    public static final String RECHAZADO = "rechazado";

    /** Formato de toda referencia que emite este servidor. */
    public static final Pattern REFERENCIA = Pattern.compile("^TZ-[0-9a-f]{32}$");

    private static final SecureRandom ALEATORIO = new SecureRandom();

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "gen_pago")
    @SequenceGenerator(name = "gen_pago", sequenceName = "seq_pago", allocationSize = 1)
    private Long id;

    @Column(name = "usuario_id", nullable = false, updatable = false)
    private long usuarioId;

    @Column(name = "plan_codigo", nullable = false, updatable = false, length = 32)
    private String planCodigo;

    @Column(nullable = false, updatable = false, length = 64)
    private String referencia;

    @Column(length = 64)
    private String transaccion;

    @Column(name = "monto_centavos", nullable = false, updatable = false)
    private long montoCentavos;

    @Column(nullable = false, updatable = false, length = 3)
    private String moneda;

    @Column(nullable = false, length = 16)
    private String estado;

    @Column(nullable = false, updatable = false)
    private Instant creado;

    @Column(nullable = false)
    private Instant actualizado;

    protected Pago() {
        // Requerido por JPA.
    }

    /** Pago pendiente recién creado. */
    public Pago(long usuarioId, String planCodigo, String referencia, long montoCentavos, String moneda,
                Instant ahora) {
        this.usuarioId = usuarioId;
        this.planCodigo = Objects.requireNonNull(planCodigo, "planCodigo");
        this.referencia = Objects.requireNonNull(referencia, "referencia");
        this.montoCentavos = montoCentavos;
        this.moneda = Objects.requireNonNull(moneda, "moneda");
        this.estado = PENDIENTE;
        this.creado = Objects.requireNonNull(ahora, "ahora");
        this.actualizado = ahora;
    }

    /** Referencia nueva: {@code TZ-} más 128 bits de {@link SecureRandom} en hexadecimal minúscula. */
    public static String nuevaReferencia() {
        byte[] bytes = new byte[16];
        ALEATORIO.nextBytes(bytes);
        return "TZ-" + HexFormat.of().formatHex(bytes);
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

    public String getReferencia() {
        return referencia;
    }

    public String getTransaccion() {
        return transaccion;
    }

    public long getMontoCentavos() {
        return montoCentavos;
    }

    public String getMoneda() {
        return moneda;
    }

    public String getEstado() {
        return estado;
    }

    public Instant getCreado() {
        return creado;
    }

    public Instant getActualizado() {
        return actualizado;
    }

    public boolean estaAprobado() {
        return APROBADO.equals(estado);
    }

    /** Aprueba el pago y fija la transacción que lo aprobó. */
    void aprobar(String transaccionAprobada, Instant ahora) {
        this.estado = APROBADO;
        this.transaccion = Objects.requireNonNull(transaccionAprobada, "transaccion");
        this.actualizado = Objects.requireNonNull(ahora, "ahora");
    }

    /** Marca el rechazo; la transacción NO se guarda. */
    void rechazar(Instant ahora) {
        this.estado = RECHAZADO;
        this.actualizado = Objects.requireNonNull(ahora, "ahora");
    }

    @Override
    public String toString() {
        // Sin referencia: es el dato que une un evento con un pago.
        return "Pago[id=" + id + ", estado=" + estado + "]";
    }
}
