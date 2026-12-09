package co.tizaia.vistas;

import co.tizaia.suscripciones.ServicioPlanes;
import java.util.List;
import org.springframework.stereotype.Component;

/** Planes activos para la vista: la misma fuente que {@code GET /api/planes}. */
@Component
class CatalogoPlanesServicio implements CatalogoPlanesVista {

    private final ServicioPlanes servicio;

    CatalogoPlanesServicio(ServicioPlanes servicio) {
        this.servicio = servicio;
    }

    @Override
    public List<PlanVista> planes() {
        return servicio.activos().stream()
                .map(p -> new PlanVista(p.getCodigo(), p.getNombre(), p.getPrecioCop()))
                .toList();
    }
}
