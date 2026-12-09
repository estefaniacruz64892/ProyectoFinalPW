package co.tizaia.suscripciones;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/planes}: catálogo público de planes activos (contrato técnico, sección 7). */
@RestController
@RequestMapping("/api/planes")
public class PlanesControlador {

    /** {@code precioCop} sale como {@code precio_cop} (snake_case). */
    public record PlanPublico(String codigo, String nombre, String descripcion, long precioCop) {
    }

    public record Planes(List<PlanPublico> planes) {
    }

    private final ServicioPlanes servicio;

    public PlanesControlador(ServicioPlanes servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public Planes listar() {
        return new Planes(servicio.activos().stream()
                .map(p -> new PlanPublico(p.getCodigo(), p.getNombre(), p.getDescripcion(), p.getPrecioCop()))
                .toList());
    }
}
