package co.tizaia.auditoria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** La auditoria se escribe en transaccion propia y siempre fuera de la de negocio. */
@ExtendWith(OutputCaptureExtension.class)
class ServicioAuditoriaTest extends PruebaAcceso {

    @Autowired
    private ServicioAuditoria auditoria;

    @Autowired
    private PlatformTransactionManager gestor;

    private TransactionTemplate transaccion() {
        return new TransactionTemplate(gestor);
    }

    private int cuenta(String tipo) {
        return jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = ?", Integer.class, tipo);
    }

    private static String tipoUnico() {
        return "t" + System.nanoTime();
    }

    @Test
    void sinTransaccionSeRegistraDeInmediato() {
        String tipo = tipoUnico();
        auditoria.registrar(tipo, null, "a@x.co", "10.0.0.1", "detalle");
        Map<String, Object> fila = jdbc.queryForMap("SELECT * FROM evento WHERE tipo = ?", tipo);
        assertThat(fila.get("email")).isEqualTo("a@x.co");
        assertThat(fila.get("ip")).isEqualTo("10.0.0.1");
        assertThat(fila.get("detalle")).isEqualTo("detalle");
        assertThat(fila.get("usuario_id")).isNull();
        assertThat(((Timestamp) fila.get("creado")).toInstant()).isEqualTo(reloj.instant());
    }

    @Test
    void conTransaccionRegistrarEsperaAlCommitYRegistrarSiempreTambien() {
        String normal = tipoUnico();
        String siempre = tipoUnico() + "s";
        transaccion().executeWithoutResult(t -> {
            auditoria.registrar(normal, null, null, null, "x");
            auditoria.registrarSiempre(siempre, null, null, null, "x");
            // Nada se escribe mientras la transaccion de negocio esta abierta.
            assertThat(cuenta(normal)).isZero();
            assertThat(cuenta(siempre)).isZero();
        });
        assertThat(cuenta(normal)).isEqualTo(1);
        assertThat(cuenta(siempre)).isEqualTo(1);
    }

    @Test
    void conRollbackSoloSeEscribeRegistrarSiempre() {
        String normal = tipoUnico();
        String siempre = tipoUnico() + "s";
        assertThatThrownBy(() -> transaccion().executeWithoutResult(t -> {
            auditoria.registrar(normal, null, null, null, "x");
            auditoria.registrarSiempre(siempre, null, null, null, "x");
            throw new IllegalStateException("fallo de negocio");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(cuenta(normal)).isZero();
        assertThat(cuenta(siempre)).isEqualTo(1);
    }

    @Test
    void nuncaSeEscribeDentroDeLaTransaccionAunConLaFilaDelUsuarioBloqueada() {
        ClientePrueba nav = cliente();
        String email = ClientePrueba.emailUnico();
        try {
            nav.registrar(email, ClientePrueba.CLAVE);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        long id = jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
        String tipo = tipoUnico();
        // La FK de evento -> usuario se autobloquearia si se escribiera con la fila bloqueada y sin terminar.
        assertTimeoutPreemptively(Duration.ofSeconds(15), () -> transaccion().executeWithoutResult(t -> {
            jdbc.queryForObject("SELECT id FROM usuario WHERE id = ? FOR UPDATE", Long.class, id);
            jdbc.update("UPDATE usuario SET version_seguridad = version_seguridad + 1 WHERE id = ?", id);
            auditoria.registrar(tipo, id, email, "10.0.0.1", "bloqueada");
            auditoria.registrarSiempre(tipo + "s", id, email, "10.0.0.1", "bloqueada");
        }));
        assertThat(cuenta(tipo)).isEqualTo(1);
        assertThat(cuenta(tipo + "s")).isEqualTo(1);
    }

    @Test
    void recortaALosLargosDeLaColumnaYQuitaElNul() {
        String tipo = "t".repeat(60);
        auditoria.registrar(tipo, null, "e".repeat(300), "1".repeat(60), "d".repeat(600) + "\0");
        Map<String, Object> fila = jdbc.queryForMap("SELECT * FROM evento WHERE tipo = ?", "t".repeat(48));
        assertThat((String) fila.get("email")).hasSize(254);
        assertThat((String) fila.get("ip")).hasSize(45);
        assertThat((String) fila.get("detalle")).hasSize(500);

        String conNul = tipoUnico();
        auditoria.registrar(conNul, null, null, null, "a\0b");
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = ?", String.class, conNul)).isEqualTo("ab");
    }

    @Test
    void noPartePorLaMitadUnCaracterSuplementario() {
        String tipo = tipoUnico();
        auditoria.registrar(tipo, null, null, null, "a".repeat(499) + "😀");
        String detalle = jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = ?", String.class, tipo);
        assertThat(detalle).isEqualTo("a".repeat(499));
    }

    @Test
    void detalleNuloSeGuardaVacioYTipoNuloComoDesconocido() {
        int antes = cuenta("desconocido");
        auditoria.registrar(null, null, null, null, null);
        assertThat(cuenta("desconocido")).isEqualTo(antes + 1);
    }

    @Test
    void unFalloDeAuditoriaSeRegistraEnElLogYNoRompeLaPeticionNiLaTransaccion(CapturedOutput salida) {
        String tipo = tipoUnico();
        // Usuario inexistente: viola la llave foranea de evento.
        auditoria.registrar(tipo, 987_654_321L, "secreto@x.co", "10.0.0.1", "detalle-secreto");
        assertThat(cuenta(tipo)).isZero();
        assertThat(salida.getAll()).contains("No se pudo registrar el evento de auditoría")
                .doesNotContain("detalle-secreto", "secreto@x.co");

        // Dentro de una transaccion: el commit del negocio no se ve afectado.
        String otro = tipoUnico();
        transaccion().executeWithoutResult(t -> {
            jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) VALUES (?, 'x', 'x', 1, false)", otro);
            auditoria.registrar(tipo, 987_654_321L, null, null, "x");
            auditoria.registrarSiempre(tipo, 987_654_321L, null, null, "x");
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM plan WHERE codigo = ?", Integer.class, otro))
                .isEqualTo(1);
        jdbc.update("DELETE FROM plan WHERE codigo = ?", otro);
    }

    @Test
    void laIpEsLaDeLaConexionYNuncaLaDeXForwardedFor() throws Exception {
        ClientePrueba nav = cliente();
        String email = ClientePrueba.emailUnico();
        nav.csrf();
        // Con cabeceras de proxy falsas el evento sigue llevando la IP real de la conexion.
        var peticion = MockMvcRequestBuilders.post("/api/auth/login")
                .contentType("application/json")
                .content("{\"email\":\"" + email + "\",\"password\":\"Otra-Clave-9999\"}")
                .header("X-Forwarded-For", "9.9.9.9")
                .header("X-Real-IP", "8.8.8.8")
                .header("Forwarded", "for=7.7.7.7")
                .session(nav.sesion())
                .header("X-CSRF-TOKEN", nav.csrf())
                .with(r -> {
                    r.setRemoteAddr(nav.ip());
                    return r;
                });
        assertThat(mvc.perform(peticion).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT ip FROM evento WHERE tipo = 'login.fallido' AND email = ?", String.class, email))
                .isEqualTo(nav.ip());
    }
}
