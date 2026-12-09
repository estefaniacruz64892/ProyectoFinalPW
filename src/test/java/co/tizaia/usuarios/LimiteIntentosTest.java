package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.RelojPrueba;
import co.tizaia.usuarios.LimiteIntentos.Ambito;
import co.tizaia.usuarios.LimiteIntentos.Reserva;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias del limite de intentos: sin Spring, con el reloj de pruebas. */
class LimiteIntentosTest {

    private RelojPrueba reloj;
    private LimiteIntentos limite;

    @BeforeEach
    void preparar() {
        reloj = new RelojPrueba();
        limite = new LimiteIntentos(reloj);
    }

    /** Reserva y deja el intento como fallo (no lo libera). */
    private boolean fallar(Ambito ambito, String sujeto, String ip) {
        return limite.reservar(ambito, sujeto, ip).permitida();
    }

    @Test
    void elSextoIntentoPorCorreoSeRechazaAunqueCambieLaIp() {
        for (int i = 0; i < 5; i++) {
            assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0." + i)).isTrue();
        }
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.99")).isFalse();
        assertThat(fallar(Ambito.LOGIN, "otro@x.co", "10.0.0.99")).isTrue();
    }

    @Test
    void elCorreoSeNormalizaSinImportarMayusculasNiEspacios() {
        for (int i = 0; i < 5; i++) {
            fallar(Ambito.LOGIN, i % 2 == 0 ? "A@X.co" : " a@x.CO ", "10.0.0." + i);
        }
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.1.1")).isFalse();
    }

    @Test
    void laIpTieneSuPropioTopeDe30() {
        for (int i = 0; i < 30; i++) {
            assertThat(fallar(Ambito.LOGIN, "u" + i + "@x.co", "10.9.9.9")).isTrue();
        }
        assertThat(fallar(Ambito.LOGIN, "nuevo@x.co", "10.9.9.9")).isFalse();
        assertThat(fallar(Ambito.LOGIN, "nuevo@x.co", "10.9.9.8")).isTrue();
    }

    @Test
    void sePuedeIntentarDeNuevoAlCumplirseLaVentanaDe15Minutos() {
        for (int i = 0; i < 5; i++) {
            fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        }
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isFalse();
        reloj.avanzar(Duration.ofMinutes(14).plusSeconds(59));
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isFalse();
        reloj.avanzar(Duration.ofSeconds(1));
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isTrue();
    }

    @Test
    void unIntentoRechazadoNoAmpliaLaVentana() {
        for (int i = 0; i < 5; i++) {
            fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        }
        reloj.avanzar(Duration.ofMinutes(10));
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isFalse();
        reloj.avanzar(Duration.ofMinutes(5));
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isTrue();
    }

    @Test
    void elExitoLimpiaElContadorDelCorreoYNoCuentaParaLaIp() {
        for (int i = 0; i < 4; i++) {
            fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        }
        Reserva ok = limite.reservar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        assertThat(ok.permitida()).isTrue();
        ok.exito();
        for (int i = 0; i < 5; i++) {
            assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isTrue();
        }
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isFalse();
    }

    @Test
    void liberarNoCuentaNiLimpia() {
        for (int i = 0; i < 4; i++) {
            fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        }
        for (int i = 0; i < 10; i++) {
            limite.reservar(Ambito.LOGIN, "a@x.co", "10.0.0.1").liberar();
        }
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isTrue();
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isFalse();
    }

    @Test
    void cerrarDosVecesUnaReservaNoDescuentaDeMas() {
        fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        Reserva r = limite.reservar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        r.liberar();
        r.liberar();
        r.exito();
        // Solo queda contado el primer fallo (cerrar una reserva ya cerrada no hace nada): caben 4 mas.
        for (int i = 0; i < 4; i++) {
            assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isTrue();
        }
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isFalse();
    }

    @Test
    void losAmbitosSonIndependientes() {
        for (int i = 0; i < 5; i++) {
            fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1");
        }
        assertThat(fallar(Ambito.LOGIN, "a@x.co", "10.0.0.1")).isFalse();
        assertThat(fallar(Ambito.RECUPERACION, "a@x.co", "10.0.0.1")).isTrue();
        assertThat(fallar(Ambito.CUENTA, "a@x.co", "10.0.0.1")).isTrue();
    }

    @Test
    void elRegistroEsSoloPorIpYDe20PorHora() {
        for (int i = 0; i < 20; i++) {
            assertThat(fallar(Ambito.REGISTRO, "distinto" + i, "10.0.0.1")).isTrue();
        }
        assertThat(fallar(Ambito.REGISTRO, "otro", "10.0.0.1")).isFalse();
        assertThat(fallar(Ambito.REGISTRO, "otro", "10.0.0.2")).isTrue();
        reloj.avanzar(Duration.ofMinutes(59));
        assertThat(fallar(Ambito.REGISTRO, "otro", "10.0.0.1")).isFalse();
        reloj.avanzar(Duration.ofMinutes(1));
        assertThat(fallar(Ambito.REGISTRO, "otro", "10.0.0.1")).isTrue();
    }

    @Test
    void conPeticionesSimultaneasNuncaSeSuperanLosCinco() throws Exception {
        int hilos = 40;
        ExecutorService pool = Executors.newFixedThreadPool(hilos);
        CountDownLatch salida = new CountDownLatch(1);
        List<Future<Boolean>> resultados = new ArrayList<>();
        for (int i = 0; i < hilos; i++) {
            String ip = "10.1.0." + i;
            resultados.add(pool.submit(() -> {
                salida.await();
                return limite.reservar(Ambito.LOGIN, "a@x.co", ip).permitida();
            }));
        }
        salida.countDown();
        int permitidas = 0;
        for (Future<Boolean> f : resultados) {
            if (f.get(10, TimeUnit.SECONDS)) {
                permitidas++;
            }
        }
        pool.shutdownNow();
        assertThat(permitidas).isEqualTo(5);
    }

    @Test
    void elNumeroDeClavesEstaAcotado() {
        for (int i = 0; i < LimiteIntentos.MAX_CLAVES + 2_500; i++) {
            limite.reservar(Ambito.REGISTRO, null, "ip-" + i);
        }
        assertThat(limite.tamano()).isLessThanOrEqualTo(LimiteIntentos.MAX_CLAVES);
    }

    @Test
    void alLlenarseSeDescartanPrimeroLasVencidas() {
        for (int i = 0; i < LimiteIntentos.MAX_CLAVES; i++) {
            limite.reservar(Ambito.REGISTRO, null, "viejo-" + i);
        }
        reloj.avanzar(Duration.ofHours(1));
        limite.reservar(Ambito.REGISTRO, null, "nuevo");
        assertThat(limite.tamano()).isEqualTo(1);
    }

    @Test
    void losCorreosSeGuardanComoHashSha256() throws Exception {
        limite.reservar(Ambito.LOGIN, "Persona@Colegio.edu.co", "10.0.0.1");
        Field campo = LimiteIntentos.class.getDeclaredField("claves");
        campo.setAccessible(true);
        Map<?, ?> claves = (Map<?, ?>) campo.get(limite);
        assertThat(claves.keySet().toString().toLowerCase()).doesNotContain("persona", "colegio");
        assertThat(claves.keySet().toString()).containsPattern("[0-9a-f]{64}");
    }
}
