package co.tizaia.suscripciones;

import java.util.Optional;

/** Puerto de consulta de la suscripción vigente (el lote 6 amplía este paquete). */
public interface ConsultaSuscripcion {

    /** Suscripción {@code ACTIVA} con {@code vence_en} posterior a ahora; vacío si no hay. */
    Optional<SuscripcionVigente> vigente(long usuarioId);
}
