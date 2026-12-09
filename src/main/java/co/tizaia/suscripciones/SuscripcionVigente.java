package co.tizaia.suscripciones;

import java.time.Instant;

/** Suscripción activa y no vencida de un usuario, tal como la muestra {@code GET /api/auth/yo}. */
public record SuscripcionVigente(String codigo, String nombre, Instant inicio, Instant fin, String estado) {
}
