package co.tizaia.admin;

import co.tizaia.auditoria.TipoEvento;
import co.tizaia.suscripciones.Plan;
import co.tizaia.suscripciones.RepositorioPlanes;
import co.tizaia.usuarios.Permisos;
import co.tizaia.usuarios.RepositorioRolPermiso;
import co.tizaia.usuarios.Roles;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lecturas del panel de administración. Cada una es una sola consulta (sin N+1) y de solo lectura. */
@Service
public class ConsultasAdmin {

    static final int MAX_USUARIOS = 500;
    static final int MAX_EVENTOS = 200;
    static final List<String> ALERTAS = List.of(TipoEvento.LOGIN_FALLIDO, TipoEvento.LOGIN_BLOQUEADO,
            TipoEvento.ACCESO_DENEGADO, TipoEvento.WEBHOOK_RECHAZADO);

    private final JdbcClient jdbc;
    private final Clock reloj;
    private final RepositorioPlanes planes;
    private final RepositorioRolPermiso matriz;

    public ConsultasAdmin(JdbcClient jdbc, Clock reloj, RepositorioPlanes planes, RepositorioRolPermiso matriz) {
        this.jdbc = jdbc;
        this.reloj = reloj;
        this.planes = planes;
        this.matriz = matriz;
    }

    @Transactional(readOnly = true)
    public Salidas.Resumen resumen() {
        Instant ahora = reloj.instant();
        OffsetDateTime ahoraUtc = ahora.atOffset(ZoneOffset.UTC);
        OffsetDateTime desde = ahora.minus(Duration.ofHours(24)).atOffset(ZoneOffset.UTC);
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM usuario) AS usuarios,
                       (SELECT count(DISTINCT usuario_id) FROM suscripcion
                         WHERE estado = 'ACTIVA' AND vence_en > :ahora) AS suscritos,
                       (SELECT COALESCE(sum(monto_centavos), 0) / 100 FROM pago WHERE estado = 'aprobado') AS ingresos,
                       (SELECT count(*) FROM caso) AS consultas,
                       (SELECT count(*) FROM evento WHERE tipo IN (:alertas) AND creado >= :desde) AS alertas
                """)
                .param("ahora", ahoraUtc)
                .param("desde", desde)
                .param("alertas", ALERTAS)
                .query((rs, fila) -> new Salidas.Resumen(rs.getLong("usuarios"), rs.getLong("suscritos"),
                        rs.getLong("ingresos"), rs.getLong("consultas"), rs.getLong("alertas")))
                .single();
    }

    /** Usuarios con rol efectivo y fin de la suscripción vigente, más recientes primero (tope 500). */
    @Transactional(readOnly = true)
    public Salidas.Usuarios usuarios() {
        OffsetDateTime ahora = reloj.instant().atOffset(ZoneOffset.UTC);
        List<Salidas.UsuarioAdmin> lista = jdbc.sql("""
                SELECT u.id, u.nombre, u.email, u.institucion, u.rol, u.estado, s.plan_codigo, s.vence_en
                  FROM usuario u
                  LEFT JOIN suscripcion s ON s.usuario_id = u.id AND s.estado = 'ACTIVA' AND s.vence_en > :ahora
                 ORDER BY u.creado DESC, u.id DESC
                 LIMIT :tope
                """)
                .param("ahora", ahora)
                .param("tope", MAX_USUARIOS)
                .query((rs, fila) -> {
                    String plan = rs.getString("plan_codigo");
                    Timestamp vence = rs.getTimestamp("vence_en");
                    return new Salidas.UsuarioAdmin(rs.getLong("id"), rs.getString("nombre"),
                            rs.getString("email"), rs.getString("institucion"),
                            rolEfectivo(rs.getString("rol"), plan), rs.getString("estado"),
                            vence == null ? null : vence.toInstant());
                })
                .list();
        return new Salidas.Usuarios(lista);
    }

    static String rolEfectivo(String rolGuardado, String planVigente) {
        if (Roles.ADMIN.equals(rolGuardado)) {
            return Roles.ADMIN;
        }
        return Roles.BASICO.equals(planVigente) || Roles.AVANZADO.equals(planVigente)
                ? planVigente : Roles.PENDIENTE;
    }

    /** Roles en orden, catálogo en su orden y matriz con los permisos de cada rol en orden de catálogo. */
    @Transactional(readOnly = true)
    public Salidas.PermisosAdmin permisos() {
        Map<String, List<String>> porRol = new LinkedHashMap<>();
        for (String rol : Roles.EFECTIVOS) {
            Set<String> concedidos = matriz.permisosDe(rol);
            List<String> ordenados = new ArrayList<>();
            for (String codigo : Permisos.catalogo().keySet()) {
                if (concedidos.contains(codigo)) {
                    ordenados.add(codigo);
                }
            }
            porRol.put(rol, ordenados);
        }
        return new Salidas.PermisosAdmin(Roles.EFECTIVOS, new LinkedHashMap<>(Permisos.catalogo()), porRol);
    }

    /** Todos los planes, activos o no, por precio. */
    @Transactional(readOnly = true)
    public Salidas.Planes planes() {
        return new Salidas.Planes(planes.findAllByOrderByPrecioCopAscCodigoAsc().stream()
                .map(ConsultasAdmin::aSalida).toList());
    }

    static Salidas.PlanAdmin aSalida(Plan p) {
        return new Salidas.PlanAdmin(p.getCodigo(), p.getNombre(), p.getDescripcion(), p.getPrecioCop(), p.isActivo());
    }

    /** Los últimos 200 eventos. */
    @Transactional(readOnly = true)
    public Salidas.Eventos eventos() {
        List<Salidas.EventoAdmin> lista = jdbc.sql("""
                SELECT creado, tipo, usuario_id, email, ip, detalle
                  FROM evento
                 ORDER BY creado DESC, id DESC
                 LIMIT :tope
                """)
                .param("tope", MAX_EVENTOS)
                .query((rs, fila) -> {
                    long usuario = rs.getLong("usuario_id");
                    Long usuarioId = rs.wasNull() ? null : usuario;
                    return new Salidas.EventoAdmin(rs.getTimestamp("creado").toInstant(), rs.getString("tipo"),
                            usuarioId, rs.getString("email"), rs.getString("ip"), rs.getString("detalle"));
                })
                .list();
        return new Salidas.Eventos(lista);
    }
}
