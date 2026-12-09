package co.tizaia.soporte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Verifica que Flyway migra y que el esquema hace cumplir sus restricciones. */
@Transactional
class EsquemaTest extends PruebaIntegracion {

    @Autowired
    private JdbcTemplate jdbc;

    private Timestamp ahora() {
        return Timestamp.from(reloj.instant());
    }

    private long crearUsuario(String email) {
        return jdbc.queryForObject("""
                INSERT INTO usuario (email, nombre, institucion, cargo, password_hash, creado)
                VALUES (?, 'Nombre', 'Institución', 'Rector', 'hash', ?) RETURNING id
                """, Long.class, email, ahora());
    }

    private void crearSuscripcion(long usuarioId, String estado) {
        Instant inicio = reloj.instant();
        jdbc.update("""
                INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado)
                VALUES (?, 'basico', ?, ?, ?)
                """, usuarioId, Timestamp.from(inicio), Timestamp.from(inicio.plus(Duration.ofDays(30))), estado);
    }

    private void crearEventoPago(String transaccion, String checksum) {
        jdbc.update("""
                INSERT INTO evento_pago (origen, checksum, transaccion, estado_pasarela, creado)
                VALUES ('webhook', ?, ?, 'APPROVED', ?)
                """, checksum, transaccion, ahora());
    }

    @Test
    void flywayAplicaLaMigracionInicial() {
        List<String> versiones = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);
        assertThat(versiones).contains("1", "2");
    }

    @Test
    void emailDebeSerUnicoYEnMinusculas() {
        crearUsuario("rector@colegio.edu.co");
        assertThatThrownBy(() -> crearUsuario("rector@colegio.edu.co"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void emailEnMayusculasSeRechaza() {
        assertThatThrownBy(() -> crearUsuario("Rector@Colegio.edu.co"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void soloUnaSuscripcionActivaPorUsuario() {
        long usuario = crearUsuario("a@colegio.edu.co");
        // Varias canceladas y una activa conviven.
        crearSuscripcion(usuario, "CANCELADA");
        crearSuscripcion(usuario, "CANCELADA");
        crearSuscripcion(usuario, "ACTIVA");
        // Otro usuario puede tener su propia activa.
        crearSuscripcion(crearUsuario("b@colegio.edu.co"), "ACTIVA");

        assertThatThrownBy(() -> crearSuscripcion(usuario, "ACTIVA"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void casoSinUsuarioFalla() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO caso (usuario_id, titulo_iv, titulo_cifrado, creado, actualizado)
                VALUES (NULL, ?, ?, ?, ?)
                """, new byte[12], new byte[16], ahora(), ahora()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void casoConUsuarioInexistenteFalla() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO caso (usuario_id, titulo_iv, titulo_cifrado, creado, actualizado)
                VALUES (999999, ?, ?, ?, ?)
                """, new byte[12], new byte[16], ahora(), ahora()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void checksumEsUnicoPeroAdmiteVariosNulos() {
        crearEventoPago("t-1", null);
        crearEventoPago("t-2", null);
        crearEventoPago("t-3", "abc");
        assertThatThrownBy(() -> crearEventoPago("t-4", "abc"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void mensajesSeEliminanConSuCaso() {
        long usuario = crearUsuario("c@colegio.edu.co");
        long caso = jdbc.queryForObject("""
                INSERT INTO caso (usuario_id, titulo_iv, titulo_cifrado, creado, actualizado)
                VALUES (?, ?, ?, ?, ?) RETURNING id
                """, Long.class, usuario, new byte[12], new byte[16], ahora(), ahora());
        jdbc.update("""
                INSERT INTO mensaje (caso_id, autor, iv, texto_cifrado, creado)
                VALUES (?, 'user', ?, ?, ?)
                """, caso, new byte[12], new byte[16], ahora());

        jdbc.update("DELETE FROM caso WHERE id = ?", caso);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM mensaje WHERE caso_id = ?", Long.class, caso))
                .isZero();
    }

    @Test
    void valoracionSoloEnRespuestasDelModelo() {
        long usuario = crearUsuario("d@colegio.edu.co");
        long caso = jdbc.queryForObject("""
                INSERT INTO caso (usuario_id, titulo_iv, titulo_cifrado, creado, actualizado)
                VALUES (?, ?, ?, ?, ?) RETURNING id
                """, Long.class, usuario, new byte[12], new byte[16], ahora(), ahora());
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO mensaje (caso_id, autor, iv, texto_cifrado, valoracion, creado)
                VALUES (?, 'user', ?, ?, 1, ?)
                """, caso, new byte[12], new byte[16], ahora()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void semillasDePlanes() {
        assertThat(jdbc.queryForObject(
                "SELECT precio_cop FROM plan WHERE codigo = 'basico' AND nombre = 'Plan Básico' AND activo",
                Long.class)).isEqualTo(20000L);
        assertThat(jdbc.queryForObject(
                "SELECT precio_cop FROM plan WHERE codigo = 'avanzado' AND nombre = 'Plan Avanzado' AND activo",
                Long.class)).isEqualTo(100000L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM plan", Long.class)).isEqualTo(2L);
    }

    @Test
    void semillasDeLaMatrizDePermisos() {
        assertThat(permisos("pendiente")).containsExactlyInAnyOrder("cuenta.ver", "pago.realizar", "historial.ver");
        assertThat(permisos("basico")).containsExactlyInAnyOrder(
                "cuenta.ver", "pago.realizar", "historial.ver", "consulta.crear");
        assertThat(permisos("avanzado")).containsExactlyInAnyOrder(
                "cuenta.ver", "pago.realizar", "historial.ver", "consulta.crear");
        assertThat(permisos("admin")).containsExactlyInAnyOrder(
                "cuenta.ver", "pago.realizar", "historial.ver", "consulta.crear",
                "admin.resumen", "admin.usuarios", "admin.permisos", "admin.planes", "admin.eventos");
    }

    @Test
    void permisosAdminSoloParaElRolAdmin() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO rol_permiso (rol, permiso) VALUES ('basico', 'admin.resumen')"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private List<String> permisos(String rol) {
        return jdbc.queryForList("SELECT permiso FROM rol_permiso WHERE rol = ?", String.class, rol);
    }
}
