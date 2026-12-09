package co.tizaia.suscripciones;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** Base de las pruebas de suscripciones: usuarios y filas creados directo en la base. */
abstract class PruebaSuscripciones extends PruebaAcceso {

    @Autowired
    protected ServicioSuscripciones servicio;

    @Autowired
    protected VencimientoSuscripciones vencimiento;

    protected record Fila(long id, String plan, Instant inicio, Instant venceEn, String estado, Instant canceladaEn) {
    }

    /** La base es compartida: lo vencido de otras pruebas se cierra para que los conteos sean exactos. */
    @BeforeEach
    void cerrarVencidasAjenas() {
        jdbc.update("UPDATE suscripcion SET estado = 'CANCELADA', cancelada_en = vence_en "
                + "WHERE estado = 'ACTIVA' AND vence_en <= ?", Timestamp.from(reloj.instant()));
    }

    protected long usuario() {
        return jdbc.queryForObject("""
                INSERT INTO usuario (email, nombre, institucion, cargo, password_hash, creado)
                VALUES (?, 'Nombre', 'Institucion', 'Rector', 'hash', ?) RETURNING id
                """, Long.class, ClientePrueba.emailUnico(), Timestamp.from(reloj.instant()));
    }

    protected String emailDe(long usuarioId) {
        return jdbc.queryForObject("SELECT email FROM usuario WHERE id = ?", String.class, usuarioId);
    }

    protected void insertar(long usuarioId, String plan, Instant inicio, Instant vence, String estado) {
        jdbc.update("INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado) "
                + "VALUES (?, ?, ?, ?, ?)", usuarioId, plan, Timestamp.from(inicio), Timestamp.from(vence), estado);
    }

    protected List<Fila> filas(long usuarioId) {
        return jdbc.query("""
                SELECT id, plan_codigo, inicio, vence_en, estado, cancelada_en
                  FROM suscripcion WHERE usuario_id = ? ORDER BY id
                """, (rs, n) -> new Fila(rs.getLong("id"), rs.getString("plan_codigo"),
                rs.getTimestamp("inicio").toInstant(), rs.getTimestamp("vence_en").toInstant(),
                rs.getString("estado"),
                rs.getTimestamp("cancelada_en") == null ? null : rs.getTimestamp("cancelada_en").toInstant()),
                usuarioId);
    }

    protected List<Fila> activas(long usuarioId) {
        return filas(usuarioId).stream().filter(f -> "ACTIVA".equals(f.estado())).toList();
    }

    protected List<String> detalles(String tipo, long usuarioId) {
        return jdbc.queryForList("SELECT detalle FROM evento WHERE tipo = ? AND usuario_id = ? ORDER BY id",
                String.class, tipo, usuarioId);
    }
}
