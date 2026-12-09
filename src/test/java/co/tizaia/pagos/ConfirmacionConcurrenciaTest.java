package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

/** Retorno y webhook (y reintentos) a la vez sobre el mismo pago: se activa exactamente una vez. */
class ConfirmacionConcurrenciaTest extends PruebaPagos {

    private static String tx() {
        return "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    /** Lanza las tareas a la vez (compuerta común) y espera a todas. */
    private static void enParalelo(List<Callable<Object>> tareas) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tareas.size());
        CountDownLatch compuerta = new CountDownLatch(1);
        try {
            List<Future<Object>> futuros = new ArrayList<>();
            for (Callable<Object> tarea : tareas) {
                futuros.add(pool.submit(() -> {
                    compuerta.await();
                    return tarea.call();
                }));
            }
            compuerta.countDown();
            for (Future<Object> f : futuros) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @RepeatedTest(5)
    void retornoYWebhookSimultaneosActivanUnSoloMes() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");
        String cuerpo = new EventoPrueba(ref, MONTO_BASICO).transaccion(id).json();

        enParalelo(List.of(
                () -> s.cliente().get("/pagos/resultado?id=" + id),
                () -> webhook(cuerpo)));

        assertThat(estadoPago(ref)).isEqualTo("aprobado");
        assertThat(transaccionPago(ref)).isEqualTo(id);
        assertThat(suscripciones(s.id())).isEqualTo(1);
        assertThat(venceEn(s.id())).isEqualTo(Instant.parse("2027-01-01T15:00:00Z"));
        assertThat(contarEventos("pago.aprobado", s.id())).isEqualTo(1);
        assertThat(contarEventos("suscripcion.activada", s.id())).isEqualTo(1);
        assertThat(contarEventos("pago.inconsistente", s.id())).isZero();
    }

    @Test
    void muchasConfirmacionesDirectasMezcladasActivanUnSoloMes() throws Exception {
        long u = usuarioDirecto();
        String ref = crearPagoBasico(u);
        String id = tx();
        TransaccionPasarela t = new TransaccionPasarela(id, ref, MONTO_BASICO, "COP", "APPROVED", "test");

        List<Callable<Object>> tareas = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tareas.add(() -> confirmacion.confirmar(EventoPago.RETORNO, t, u, null, null));
        }
        for (int i = 0; i < 4; i++) {
            String checksum = EventoPrueba.sha256("checksum-" + i + id);
            tareas.add(() -> confirmacion.confirmar(EventoPago.WEBHOOK, t, null, checksum, null));
        }
        enParalelo(tareas);

        assertThat(suscripciones(u)).isEqualTo(1);
        assertThat(venceEn(u)).isEqualTo(Instant.parse("2027-01-01T15:00:00Z"));
        assertThat(contarEventos("pago.aprobado", u)).isEqualTo(1);
    }

    @Test
    void aprobadoYRechazadoSimultaneosTerminanAprobado() throws Exception {
        long u = usuarioDirecto();
        String ref = crearPagoBasico(u);
        String bueno = tx();
        String malo = tx();
        TransaccionPasarela aprobada = new TransaccionPasarela(bueno, ref, MONTO_BASICO, "COP", "APPROVED", "test");
        TransaccionPasarela rechazada = new TransaccionPasarela(malo, ref, MONTO_BASICO, "COP", "DECLINED", "test");

        enParalelo(List.of(
                () -> confirmacion.confirmar(EventoPago.WEBHOOK, aprobada, null, EventoPrueba.sha256("a" + bueno), null),
                () -> confirmacion.confirmar(EventoPago.WEBHOOK, rechazada, null, EventoPrueba.sha256("b" + malo), null)));

        assertThat(estadoPago(ref)).isEqualTo("aprobado");
        assertThat(transaccionPago(ref)).isEqualTo(bueno);
        assertThat(suscripciones(u)).isEqualTo(1);
    }
}
