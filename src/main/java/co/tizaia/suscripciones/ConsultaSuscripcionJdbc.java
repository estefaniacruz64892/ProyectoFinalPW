package co.tizaia.suscripciones;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lee la suscripción vigente directamente de las tablas, usando el reloj inyectado. */
@Component
class ConsultaSuscripcionJdbc implements ConsultaSuscripcion {

    private final JdbcClient jdbc;
    private final Clock reloj;

    ConsultaSuscripcionJdbc(JdbcClient jdbc, Clock reloj) {
        this.jdbc = jdbc;
        this.reloj = reloj;
    }

    @Override
    public Optional<SuscripcionVigente> vigente(long usuarioId) {
        OffsetDateTime ahora = reloj.instant().atOffset(ZoneOffset.UTC);
        return jdbc.sql("""
                SELECT s.plan_codigo, p.nombre, s.inicio, s.vence_en, s.estado
                  FROM suscripcion s
                  JOIN plan p ON p.codigo = s.plan_codigo
                 WHERE s.usuario_id = :usuario AND s.estado = 'ACTIVA' AND s.vence_en > :ahora
                """)
                .param("usuario", usuarioId)
                .param("ahora", ahora)
                .query((rs, fila) -> new SuscripcionVigente(
                        rs.getString("plan_codigo"),
                        rs.getString("nombre"),
                        rs.getObject("inicio", OffsetDateTime.class).toInstant(),
                        rs.getObject("vence_en", OffsetDateTime.class).toInstant(),
                        rs.getString("estado")))
                .optional();
    }
}
