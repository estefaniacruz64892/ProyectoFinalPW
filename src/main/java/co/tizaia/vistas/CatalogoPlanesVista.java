package co.tizaia.vistas;

import java.util.List;

/** Planes activos para la vista de planes. */
public interface CatalogoPlanesVista {

    /** Planes activos ordenados por precio ascendente. */
    List<PlanVista> planes();
}
