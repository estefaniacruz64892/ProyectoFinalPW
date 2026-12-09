package co.tizaia.suscripciones;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Catálogo de planes activos; lo comparten {@code GET /api/planes} y la vista de planes. */
@Service
public class ServicioPlanes {

    private final RepositorioPlanes planes;

    public ServicioPlanes(RepositorioPlanes planes) {
        this.planes = planes;
    }

    /** Planes activos ordenados por precio ascendente. */
    @Transactional(readOnly = true)
    public List<Plan> activos() {
        return planes.findByActivoTrueOrderByPrecioCopAscCodigoAsc();
    }
}
