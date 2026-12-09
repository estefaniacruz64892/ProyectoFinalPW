package co.tizaia.suscripciones;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Tarea de vencimiento: marca, audita una vez, tolera fallos y convive con las renovaciones. */
class VencimientoSuscripcionesTest extends PruebaSuscripciones {

    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");

    @Autowired
    private PlatformTransactionManager gestor;

    @Test
    void marcaCanceladaLoVencidaYAuditaUnaSolaVez() {
        long vencida = usuario();
        long justoAhora = usuario();
        long vigente = usuario();
        insertar(vencida, "basico", T0.minus(Duration.ofDays(31)), T0.minus(Duration.ofDays(1)), "ACTIVA");
        insertar(justoAhora, "avanzado", T0.minus(Duration.ofDays(31)), T0, "ACTIVA");
        insertar(vigente, "basico", T0.minus(Duration.ofDays(1)), T0.plus(Duration.ofNanos(1_000)), "ACTIVA");

        assertThat(vencimiento.cancelarVencidas()).isEqualTo(2);

        assertThat(filas(vencida).get(0).estado()).isEqualTo("CANCELADA");
        assertThat(filas(vencida).get(0).canceladaEn()).isEqualTo(T0);
        assertThat(filas(justoAhora).get(0).estado()).isEqualTo("CANCELADA");
        assertThat(filas(vigente).get(0).estado()).isEqualTo("ACTIVA");
        assertThat(filas(vigente).get(0).canceladaEn()).isNull();
        assertThat(detalles("suscripcion.cancelada", vencida)).hasSize(1);
        assertThat(detalles("suscripcion.cancelada", vencida).get(0))
                .startsWith("plan=basico").doesNotContain(emailDe(vencida));
        assertThat(detalles("suscripcion.cancelada", justoAhora)).hasSize(1);
        assertThat(detalles("suscripcion.cancelada", vigente)).isEmpty();

        // Segunda ejecucion: nada que hacer y ningun evento nuevo.
        assertThat(vencimiento.cancelarVencidas()).isZero();
        assertThat(detalles("suscripcion.cancelada", vencida)).hasSize(1);
        assertThat(detalles("suscripcion.cancelada", justoAhora)).hasSize(1);
    }

    @Test
    void procesaMasDeUnLote() {
        String prefijo = "lote" + UUID.randomUUID().toString().substring(0, 8);
        int cantidad = VencimientoSuscripciones.TAMANO_LOTE + 20;
        jdbc.update("""
                INSERT INTO usuario (email, nombre, institucion, cargo, password_hash, creado)
                SELECT ? || g || '@colegio.edu.co', 'N', 'I', 'C', 'hash', now() FROM generate_series(1, ?) g
                """, prefijo, cantidad);
        jdbc.update("""
                INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado)
                SELECT id, 'basico', ?, ?, 'ACTIVA' FROM usuario WHERE email LIKE ?
                """, java.sql.Timestamp.from(T0.minus(Duration.ofDays(40))),
                java.sql.Timestamp.from(T0.minus(Duration.ofDays(10))), prefijo + "%");

        assertThat(vencimiento.cancelarVencidas()).isEqualTo(cantidad);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM suscripcion s JOIN usuario u ON u.id = s.usuario_id
                 WHERE u.email LIKE ? AND s.estado = 'CANCELADA'
                """, Integer.class, prefijo + "%")).isEqualTo(cantidad);
    }

    @Test
    void unaRenovadaNoSeCancela() {
        long u = usuario();
        servicio.activar(u, "basico", null);
        reloj.avanzar(Duration.ofDays(20));
        servicio.activar(u, "basico", null); // renovada: vence 1 feb

        // Puede cerrar suscripciones ajenas (la base es compartida); la renovada no.
        vencimiento.cancelarVencidas();
        assertThat(activas(u)).hasSize(1);
        assertThat(detalles("suscripcion.cancelada", u)).isEmpty();
    }

    @Test
    void unFalloEnUnaSuscripcionSeRegistraYNoDetieneAlResto() {
        long mala = usuario();
        long buena = usuario();
        insertar(mala, "basico", T0.minus(Duration.ofDays(40)), T0.minus(Duration.ofDays(10)), "ACTIVA");
        insertar(buena, "basico", T0.minus(Duration.ofDays(40)), T0.minus(Duration.ofDays(9)), "ACTIVA");
        jdbc.execute("""
                CREATE FUNCTION fallar_prueba() RETURNS trigger AS $$
                BEGIN
                    IF OLD.usuario_id = %d THEN RAISE EXCEPTION 'fallo de prueba'; END IF;
                    RETURN NEW;
                END $$ LANGUAGE plpgsql
                """.formatted(mala));
        jdbc.execute("CREATE TRIGGER fallar_prueba BEFORE UPDATE ON suscripcion "
                + "FOR EACH ROW EXECUTE FUNCTION fallar_prueba()");
        try {
            assertThat(vencimiento.cancelarVencidas()).isEqualTo(1);
            assertThat(filas(mala).get(0).estado()).isEqualTo("ACTIVA");
            assertThat(detalles("suscripcion.cancelada", mala)).isEmpty();
            assertThat(filas(buena).get(0).estado()).isEqualTo("CANCELADA");
            assertThat(detalles("suscripcion.cancelada", buena)).hasSize(1);
        } finally {
            jdbc.execute("DROP TRIGGER fallar_prueba ON suscripcion");
            jdbc.execute("DROP FUNCTION fallar_prueba()");
        }

        // Pasado el fallo, la siguiente ejecucion termina el trabajo.
        assertThat(vencimiento.cancelarVencidas()).isEqualTo(1);
        assertThat(filas(mala).get(0).estado()).isEqualTo("CANCELADA");
    }

    @Test
    void laTareaProgramadaNoHaceNadaSiEstaDesactivada() {
        long u = usuario();
        insertar(u, "basico", T0.minus(Duration.ofDays(40)), T0.minus(Duration.ofDays(10)), "ACTIVA");
        vencimiento.programada(); // tiza.vencimiento.activo=false en las pruebas
        assertThat(filas(u).get(0).estado()).isEqualTo("ACTIVA");
    }

    @Test
    void contraUnaRenovacionSimultaneaSiempreQuedaUnaSolaActivaYVigente() throws Exception {
        for (int vuelta = 0; vuelta < 5; vuelta++) {
            long u = usuario();
            insertar(u, "basico", T0.minus(Duration.ofDays(40)), T0.minus(Duration.ofSeconds(1)), "ACTIVA");

            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                // El hilo de la prueba retiene el bloqueo del usuario: ambos tropiezan con el.
                CountDownLatch listosParaSoltar = new CountDownLatch(1);
                TransactionTemplate tx = new TransactionTemplate(gestor);
                Future<?> bloqueo = pool.submit(() -> tx.executeWithoutResult(estado -> {
                    jdbc.queryForObject("SELECT id FROM usuario WHERE id = ? FOR UPDATE", Long.class, u);
                    listosParaSoltar.countDown();
                    esperar(300);
                }));
                assertThat(listosParaSoltar.await(10, TimeUnit.SECONDS)).isTrue();
                Future<Integer> tarea = pool.submit(() -> vencimiento.cancelarVencidas());
                Future<Suscripcion> pago = pool.submit(() -> servicio.activar(u, "basico", null));
                bloqueo.get(30, TimeUnit.SECONDS);
                tarea.get(30, TimeUnit.SECONDS);
                pago.get(30, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }

            List<Fila> todas = filas(u);
            assertThat(todas).hasSize(2);
            assertThat(activas(u)).hasSize(1);
            assertThat(activas(u).get(0).venceEn()).isAfter(T0);
            // El rastro de la cancelacion sale exactamente una vez: de la tarea si llego primero, de activar si no.
            assertThat(detalles("suscripcion.cancelada", u)).hasSize(1);
            assertThat(detalles("suscripcion.activada", u)).hasSize(1);
        }
    }

    private static void esperar(long milisegundos) {
        try {
            Thread.sleep(milisegundos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
