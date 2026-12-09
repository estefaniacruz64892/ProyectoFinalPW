package co.tizaia.suscripciones;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Marca como {@code CANCELADA} las suscripciones {@code ACTIVA} ya vencidas. Es solo limpieza: el
 * acceso nunca depende de ella (la vigencia se decide por {@code vence_en}).
 *
 * <p>Cada suscripción se cierra en su propia transacción, con el mismo orden de bloqueo que
 * {@link ServicioSuscripciones} (primero la fila {@code usuario}, luego la suscripción) y con un
 * {@code UPDATE} condicional ({@code estado='ACTIVA' AND vence_en <= ahora}). Si un pago renovó la
 * suscripción mientras tanto, el {@code UPDATE} no encuentra fila y no se toca. La auditoría
 * ({@code suscripcion.cancelada}) se escribe después del commit, una sola vez por suscripción.
 * Un fallo en una suscripción o en una ejecución se registra (solo la clase) y no detiene la tarea.
 */
@Component
public class VencimientoSuscripciones {

    static final int TAMANO_LOTE = 100;
    static final int MAX_LOTES_POR_EJECUCION = 50;

    private static final Logger log = LoggerFactory.getLogger(VencimientoSuscripciones.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaccion;
    private final ServicioAuditoria auditoria;
    private final Clock reloj;
    private final PropiedadesVencimiento propiedades;

    public VencimientoSuscripciones(JdbcClient jdbc, PlatformTransactionManager gestor,
                                    ServicioAuditoria auditoria, Clock reloj,
                                    PropiedadesVencimiento propiedades) {
        this.jdbc = jdbc;
        this.transaccion = new TransactionTemplate(gestor);
        this.auditoria = auditoria;
        this.reloj = reloj;
        this.propiedades = propiedades;
    }

    /** Disparador programado; con {@code tiza.vencimiento.activo=false} no hace nada. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void programada() {
        if (!propiedades.activo()) {
            return;
        }
        try {
            cancelarVencidas();
        } catch (RuntimeException e) {
            log.error("Falló la tarea de vencimiento de suscripciones: {}", e.getClass().getName());
        }
    }

    /**
     * Cancela lo vencido, por lotes. Se puede invocar a mano (pruebas).
     *
     * @return cuántas suscripciones cerró esta ejecución
     */
    public int cancelarVencidas() {
        int total = 0;
        for (int lote = 0; lote < MAX_LOTES_POR_EJECUCION; lote++) {
            List<Candidata> candidatas;
            try {
                candidatas = buscarVencidas();
            } catch (RuntimeException e) {
                log.error("No se pudieron buscar suscripciones vencidas: {}", e.getClass().getName());
                break;
            }
            int cerradas = 0;
            for (Candidata candidata : candidatas) {
                try {
                    Optional<Cancelada> cancelada = transaccion.execute(estado -> cancelar(candidata));
                    if (cancelada != null && cancelada.isPresent()) {
                        cerradas++;
                        auditar(cancelada.get());
                    }
                } catch (RuntimeException e) {
                    log.error("No se pudo cancelar una suscripción vencida: {}", e.getClass().getName());
                }
            }
            total += cerradas;
            // Sin avance (o último lote parcial) se termina: lo que falle se reintenta en la próxima ejecución.
            if (cerradas == 0 || candidatas.size() < TAMANO_LOTE) {
                break;
            }
        }
        return total;
    }

    private List<Candidata> buscarVencidas() {
        OffsetDateTime ahora = reloj.instant().atOffset(ZoneOffset.UTC);
        return jdbc.sql("""
                SELECT id, usuario_id FROM suscripcion
                 WHERE estado = 'ACTIVA' AND vence_en <= :ahora
                 ORDER BY vence_en, id
                 LIMIT :lote
                """)
                .param("ahora", ahora)
                .param("lote", TAMANO_LOTE)
                .query((rs, fila) -> new Candidata(rs.getLong("id"), rs.getLong("usuario_id")))
                .list();
    }

    /** Dentro de la transacción: bloquea al usuario y cierra la suscripción si sigue vencida. */
    private Optional<Cancelada> cancelar(Candidata candidata) {
        Optional<String> email = jdbc.sql("SELECT email FROM usuario WHERE id = :id FOR UPDATE")
                .param("id", candidata.usuarioId())
                .query(String.class)
                .optional();
        if (email.isEmpty()) {
            return Optional.empty();
        }
        // La hora se toma con el bloqueo ya tomado.
        OffsetDateTime ahora = reloj.instant().atOffset(ZoneOffset.UTC);
        return jdbc.sql("""
                UPDATE suscripcion
                   SET estado = 'CANCELADA', cancelada_en = :ahora
                 WHERE id = :id AND estado = 'ACTIVA' AND vence_en <= :ahora
                RETURNING plan_codigo, vence_en
                """)
                .param("id", candidata.id())
                .param("ahora", ahora)
                .query((rs, fila) -> new Cancelada(candidata.usuarioId(), email.get(),
                        rs.getString("plan_codigo"),
                        rs.getObject("vence_en", OffsetDateTime.class).toInstant()))
                .optional();
    }

    private void auditar(Cancelada c) {
        auditoria.registrar(TipoEvento.SUSCRIPCION_CANCELADA, c.usuarioId(), c.email(), null,
                "plan=" + c.plan() + "; vencio=" + c.venceEn() + "; vencimiento");
    }

    private record Candidata(long id, long usuarioId) {
    }

    private record Cancelada(long usuarioId, String email, String plan, Instant venceEn) {
    }
}
