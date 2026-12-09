package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Dos escrituras simultáneas sobre el mismo caso quedan en orden gracias al bloqueo del caso. */
class ConsultasConcurrenciaTest extends PruebaConsultas {

    @Test
    void dosEnviosSimultaneosQuedanOrdenadosUserModelUserModel() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "Inicial");
        p.nav().csrf(); // el token se obtiene antes, fuera de los hilos
        motor.demoraMs(300); // ensancha la ventana en la que se solaparían sin el bloqueo
        motor.restablecerLlamadas();

        CountDownLatch salida = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<MvcResult>> futuros = new ArrayList<>();
            for (String texto : List.of("Concurrente A", "Concurrente B")) {
                futuros.add(pool.submit(() -> {
                    salida.await();
                    return p.nav().post("/api/casos/" + casoId + "/mensajes", texto(texto));
                }));
            }
            salida.countDown();
            for (Future<MvcResult> futuro : futuros) {
                estado(futuro.get(60, TimeUnit.SECONDS), 200);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(autoresEnBase(casoId)).containsExactly("user", "model", "user", "model", "user", "model");
        List<Long> ids = idsEnBase(casoId);
        assertThat(ids).isSorted();
        // Cada pregunta quedó pegada a SU respuesta.
        List<String> hilo = hilo(p, casoId);
        for (int i = 0; i < hilo.size(); i += 2) {
            assertThat(hilo.get(i + 1)).isEqualTo("model:RESPUESTA a: " + hilo.get(i).substring("user:".length()));
        }
        // Se serializaron: la segunda llamada al motor ya vio la pareja de la primera.
        assertThat(motor.llamadas()).hasSize(2);
        assertThat(motor.llamadas().stream().map(l -> l.contexto().size()).toList()).containsExactly(2, 4);
    }

    @Test
    void unEnvioYUnaRegeneracionSimultaneosNoCorrompenElHilo() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "Inicial");
        p.nav().csrf();
        motor.demoraMs(200);

        CountDownLatch salida = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<MvcResult> envio = pool.submit(() -> {
                salida.await();
                return p.nav().post("/api/casos/" + casoId + "/mensajes", texto("Nueva"));
            });
            Future<MvcResult> regeneracion = pool.submit(() -> {
                salida.await();
                return p.nav().post("/api/casos/" + casoId + "/regenerar", java.util.Map.of());
            });
            salida.countDown();
            estado(envio.get(60, TimeUnit.SECONDS), 200);
            estado(regeneracion.get(60, TimeUnit.SECONDS), 200);
        } finally {
            pool.shutdownNow();
        }
        assertThat(autoresEnBase(casoId)).containsExactly("user", "model", "user", "model");
        assertThat(hilo(p, casoId)).containsExactly("user:Inicial", "model:RESPUESTA a: Inicial",
                "user:Nueva", "model:RESPUESTA a: Nueva");
    }
}
