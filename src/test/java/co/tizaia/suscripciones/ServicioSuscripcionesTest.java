package co.tizaia.suscripciones;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.tizaia.config.ErrorNegocio;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code ServicioSuscripciones.activar}: nueva, renovación, cambio de plan, vencidas y meses calendario. */
class ServicioSuscripcionesTest extends PruebaSuscripciones {

    @Autowired
    private PlatformTransactionManager gestor;

    // 2026-12-01T15:00Z = 10:00 en Bogotá
    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");

    @Test
    void nuevaSuscripcionDuraUnMesDesdeAhora() {
        long u = usuario();
        Suscripcion s = servicio.activar(u, "basico", "10.9.9.9");

        assertThat(s.getId()).isNotNull();
        assertThat(s.getPlanCodigo()).isEqualTo("basico");
        assertThat(s.getEstado()).isEqualTo("ACTIVA");
        assertThat(s.getInicio()).isEqualTo(T0);
        assertThat(s.getVenceEn()).isEqualTo(Instant.parse("2027-01-01T15:00:00Z"));
        assertThat(filas(u)).hasSize(1);

        List<String> eventos = detalles("suscripcion.activada", u);
        assertThat(eventos).containsExactly("plan=basico; vence=2027-01-01T15:00:00Z; nueva");
        assertThat(eventos.get(0)).doesNotContain(emailDe(u));
        assertThat(jdbc.queryForObject("SELECT ip FROM evento WHERE tipo = 'suscripcion.activada' AND usuario_id = ?",
                String.class, u)).isEqualTo("10.9.9.9");
    }

    @Test
    void ipNulaEsValida() {
        long u = usuario();
        servicio.activar(u, "basico", null);
        assertThat(detalles("suscripcion.activada", u)).hasSize(1);
    }

    @Test
    void renovarElMismoPlanVigenteSumaUnMesAlVencimiento() {
        long u = usuario();
        servicio.activar(u, "basico", null);
        reloj.avanzar(Duration.ofDays(3));

        Suscripcion renovada = servicio.activar(u, "basico", null);

        assertThat(renovada.getVenceEn()).isEqualTo(Instant.parse("2027-02-01T15:00:00Z"));
        assertThat(renovada.getInicio()).isEqualTo(T0);
        List<Fila> todas = filas(u);
        assertThat(todas).hasSize(1);
        assertThat(todas.get(0).estado()).isEqualTo("ACTIVA");
        assertThat(detalles("suscripcion.activada", u)).last().asString().endsWith("renovada")
                .contains("vence=2027-02-01T15:00:00Z");
    }

    @Test
    void cambiarDePlanCancelaLaAnteriorYAbreUnaNuevaDesdeAhora() {
        long u = usuario();
        servicio.activar(u, "basico", null);
        reloj.avanzar(Duration.ofDays(5));
        Instant ahora = reloj.instant();

        Suscripcion nueva = servicio.activar(u, "avanzado", null);

        assertThat(nueva.getPlanCodigo()).isEqualTo("avanzado");
        assertThat(nueva.getInicio()).isEqualTo(ahora);
        assertThat(nueva.getVenceEn()).isEqualTo(Instant.parse("2027-01-06T15:00:00Z"));
        List<Fila> todas = filas(u);
        assertThat(todas).hasSize(2);
        assertThat(todas.get(0).estado()).isEqualTo("CANCELADA");
        assertThat(todas.get(0).canceladaEn()).isEqualTo(ahora);
        assertThat(todas.get(1).estado()).isEqualTo("ACTIVA");
        assertThat(activas(u)).hasSize(1);
        assertThat(detalles("suscripcion.activada", u)).last().asString().endsWith("cambio de plan");
    }

    @Test
    void vencidaTodaviaActivaSeCancelaYSeAbreUnaNueva() {
        long u = usuario();
        insertar(u, "basico", T0.minus(Duration.ofDays(40)), T0.minus(Duration.ofDays(10)), "ACTIVA");

        Suscripcion nueva = servicio.activar(u, "basico", null);

        assertThat(nueva.getInicio()).isEqualTo(T0);
        assertThat(nueva.getVenceEn()).isEqualTo(Instant.parse("2027-01-01T15:00:00Z"));
        List<Fila> todas = filas(u);
        assertThat(todas).hasSize(2);
        assertThat(todas.get(0).estado()).isEqualTo("CANCELADA");
        assertThat(todas.get(0).canceladaEn()).isEqualTo(T0);
        assertThat(activas(u)).hasSize(1);
        assertThat(detalles("suscripcion.activada", u)).last().asString().endsWith("nueva");
    }

    @Test
    void cancelarUnaVencidaAlActivarAudita_suscripcionCanceladaConMotivoVencida() {
        long u = usuario();
        Instant vencio = T0.minus(Duration.ofDays(10));
        insertar(u, "avanzado", T0.minus(Duration.ofDays(40)), vencio, "ACTIVA");

        servicio.activar(u, "basico", "10.1.1.1");

        assertThat(detalles("suscripcion.cancelada", u))
                .containsExactly("plan=avanzado; vencio=" + vencio + "; vencida");
        assertThat(jdbc.queryForObject("SELECT ip FROM evento WHERE tipo = 'suscripcion.cancelada' "
                + "AND usuario_id = ?", String.class, u)).isEqualTo("10.1.1.1");
        assertThat(detalles("suscripcion.activada", u)).hasSize(1);
    }

    @Test
    void cancelarPorCambioDePlanAudita_suscripcionCanceladaConMotivoCambioDePlan() {
        long u = usuario();
        Suscripcion primera = servicio.activar(u, "basico", null);
        reloj.avanzar(Duration.ofDays(2));

        servicio.activar(u, "avanzado", null);

        assertThat(detalles("suscripcion.cancelada", u))
                .containsExactly("plan=basico; vencio=" + primera.getVenceEn() + "; cambio de plan");
    }

    @Test
    void renovarOActivarSinPrevioNoAuditaCancelacion() {
        long u = usuario();
        servicio.activar(u, "basico", null);
        servicio.activar(u, "basico", null);
        assertThat(detalles("suscripcion.cancelada", u)).isEmpty();
    }

    @Test
    void activarPagadoNoExigeQueElPlanSigaActivoPeroSiQueExista() {
        long u = usuario();
        jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) "
                + "VALUES ('retirado_prueba', 'Retirado', 'Ya no se vende', 1000, false)");
        try {
            Suscripcion s = servicio.activarPagado(u, "retirado_prueba", null);
            assertThat(s.getPlanCodigo()).isEqualTo("retirado_prueba");
            assertThat(activas(u)).hasSize(1);
            assertThatThrownBy(() -> servicio.activar(usuario(), "retirado_prueba", null))
                    .isInstanceOfSatisfying(ErrorNegocio.class,
                            e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
            assertThatThrownBy(() -> servicio.activarPagado(usuario(), "no-existe", null))
                    .isInstanceOfSatisfying(ErrorNegocio.class,
                            e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
        } finally {
            jdbc.update("DELETE FROM suscripcion WHERE plan_codigo = 'retirado_prueba'");
            jdbc.update("DELETE FROM plan WHERE codigo = 'retirado_prueba'");
        }
    }

    @Test
    void vencidaExactamenteAhoraSeTrataComoVencida() {
        long u = usuario();
        insertar(u, "avanzado", T0.minus(Duration.ofDays(30)), T0, "ACTIVA");

        Suscripcion nueva = servicio.activar(u, "avanzado", null);

        assertThat(nueva.getInicio()).isEqualTo(T0);
        assertThat(filas(u)).hasSize(2);
        assertThat(activas(u)).hasSize(1);
    }

    @Test
    void finDeMesConservaLaHoraYUsaElUltimoDia() {
        // 31 ene 10:00 Bogotá -> 28 feb 10:00 (2027 no es bisiesto)
        reloj.fijar(Instant.parse("2027-01-31T15:00:00Z"));
        long u = usuario();
        Suscripcion s = servicio.activar(u, "basico", null);
        assertThat(s.getVenceEn()).isEqualTo(Instant.parse("2027-02-28T15:00:00Z"));

        // Renovar desde el 28 NO vuelve al 31: da el 28 de marzo.
        Suscripcion renovada = servicio.activar(u, "basico", null);
        assertThat(renovada.getVenceEn()).isEqualTo(Instant.parse("2027-03-28T15:00:00Z"));
    }

    @Test
    void anoBisiestoDa29DeFebrero() {
        reloj.fijar(Instant.parse("2028-01-31T15:00:00Z"));
        Suscripcion s = servicio.activar(usuario(), "basico", null);
        assertThat(s.getVenceEn()).isEqualTo(Instant.parse("2028-02-29T15:00:00Z"));
    }

    @Test
    void elMesSeCalculaEnHoraDeBogotaNoEnUtc() {
        // 31 ene 03:00Z = 30 ene 22:00 en Bogotá -> +1 mes = 28 feb 22:00 Bogotá = 1 mar 03:00Z
        assertThat(ServicioSuscripciones.masUnMes(Instant.parse("2027-01-31T03:00:00Z")))
                .isEqualTo(Instant.parse("2027-03-01T03:00:00Z"));
        // 30 nov -> 30 dic; 31 oct -> 30 nov; fin de año
        assertThat(ServicioSuscripciones.masUnMes(Instant.parse("2026-10-31T15:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-30T15:00:00Z"));
        assertThat(ServicioSuscripciones.masUnMes(Instant.parse("2026-12-31T15:00:00Z")))
                .isEqualTo(Instant.parse("2027-01-31T15:00:00Z"));
    }

    @Test
    void planInexistenteNuloOVacioDan400() {
        long u = usuario();
        for (String codigo : new String[] {"no-existe", "", null, "BASICO"}) {
            assertThatThrownBy(() -> servicio.activar(u, codigo, null))
                    .isInstanceOfSatisfying(ErrorNegocio.class,
                            e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThat(filas(u)).isEmpty();
        assertThat(detalles("suscripcion.activada", u)).isEmpty();
    }

    @Test
    void planInactivoDa400SinEfectos() {
        jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) "
                + "VALUES ('inactivo_prueba', 'Inactivo', 'No se vende', 1000, false)");
        try {
            long u = usuario();
            assertThatThrownBy(() -> servicio.activar(u, "inactivo_prueba", null))
                    .isInstanceOfSatisfying(ErrorNegocio.class,
                            e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
            assertThat(filas(u)).isEmpty();
        } finally {
            jdbc.update("DELETE FROM plan WHERE codigo = 'inactivo_prueba'");
        }
    }

    @Test
    void usuarioInexistenteDa404() {
        assertThatThrownBy(() -> servicio.activar(987_654_321L, "basico", null))
                .isInstanceOfSatisfying(ErrorNegocio.class,
                        e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void participaEnLaTransaccionDeQuienLlamaYSeRevierteConEllaSinAuditar() {
        long u = usuario();
        TransactionTemplate tx = new TransactionTemplate(gestor);
        assertThatThrownBy(() -> tx.executeWithoutResult(estado -> {
            servicio.activar(u, "basico", null);
            throw new IllegalStateException("fallo del pago");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(filas(u)).isEmpty();
        assertThat(detalles("suscripcion.activada", u)).isEmpty();

        // Con commit de la transaccion externa: queda la suscripcion y UN evento.
        tx.executeWithoutResult(estado -> servicio.activar(u, "basico", null));
        assertThat(filas(u)).hasSize(1);
        assertThat(detalles("suscripcion.activada", u)).hasSize(1);
    }

    @Test
    void dosActivacionesSimultaneasDelMismoUsuarioDanDosMesesYUnaSolaActiva() throws Exception {
        long u = usuario();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch salida = new CountDownLatch(1);
            List<Future<Suscripcion>> futuros = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<Suscripcion> tarea = () -> {
                    salida.await();
                    return servicio.activar(u, "basico", null);
                };
                futuros.add(pool.submit(tarea));
            }
            salida.countDown();
            for (Future<Suscripcion> f : futuros) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        List<Fila> activas = activas(u);
        assertThat(activas).hasSize(1);
        assertThat(filas(u)).hasSize(1);
        assertThat(activas.get(0).venceEn()).isEqualTo(Instant.parse("2027-02-01T15:00:00Z"));
        assertThat(detalles("suscripcion.activada", u)).hasSize(2)
                .anyMatch(d -> d.endsWith("nueva")).anyMatch(d -> d.endsWith("renovada"));
    }

    @Test
    void indiceUnicoImpideDosActivasPeroPermiteHistorial() {
        long u = usuario();
        insertar(u, "basico", T0, T0.plus(Duration.ofDays(30)), "ACTIVA");
        assertThatThrownBy(() -> insertar(u, "avanzado", T0, T0.plus(Duration.ofDays(30)), "ACTIVA"))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Canceladas, todas las que se quiera
        insertar(u, "basico", T0, T0.plus(Duration.ofDays(30)), "CANCELADA");
        insertar(u, "basico", T0, T0.plus(Duration.ofDays(30)), "CANCELADA");
        // Y el periodo debe ser positivo
        assertThatThrownBy(() -> jdbc.update("INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado) "
                + "VALUES (?, 'basico', ?, ?, 'CANCELADA')", u, Timestamp.from(T0), Timestamp.from(T0)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(activas(u)).hasSize(1);
    }
}
