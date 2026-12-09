package co.tizaia.suscripciones;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Plan comercial (tabla {@code plan}). El código es la clave natural ({@code basico}, {@code avanzado}). */
@Entity
@Table(name = "plan")
public class Plan {

    @Id
    @Column(length = 32)
    private String codigo;

    @Column(nullable = false, length = 80)
    private String nombre;

    @Column(nullable = false, length = 400)
    private String descripcion;

    @Column(name = "precio_cop", nullable = false)
    private long precioCop;

    @Column(nullable = false)
    private boolean activo;

    protected Plan() {
        // Requerido por JPA.
    }

    /** Aplica valores ya validados (los pagos ya creados guardan su propio monto). */
    public void actualizar(String nombre, String descripcion, long precioCop, boolean activo) {
        this.nombre = nombre;
        this.descripcion = descripcion;
        this.precioCop = precioCop;
        this.activo = activo;
    }

    public String getCodigo() {
        return codigo;
    }

    public String getNombre() {
        return nombre;
    }

    public String getDescripcion() {
        return descripcion;
    }

    public long getPrecioCop() {
        return precioCop;
    }

    public boolean isActivo() {
        return activo;
    }
}
