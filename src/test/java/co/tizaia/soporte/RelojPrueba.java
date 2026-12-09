package co.tizaia.soporte;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Reloj mutable para pruebas: se fija o se avanza a voluntad. */
public class RelojPrueba extends Clock {

    /** Instante inicial de cada prueba. */
    public static final Instant INICIO = Instant.parse("2026-12-01T15:00:00Z");

    private volatile Instant actual = INICIO;

    public void fijar(Instant instante) {
        this.actual = instante;
    }

    public void avanzar(Duration duracion) {
        this.actual = this.actual.plus(duracion);
    }

    public void restablecer() {
        this.actual = INICIO;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zona) {
        return Clock.fixed(actual, zona);
    }

    @Override
    public Instant instant() {
        return actual;
    }

    /** Sustituye el reloj de la aplicacion por este en las pruebas. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuracion {

        @Bean
        @Primary
        public RelojPrueba relojPrueba() {
            return new RelojPrueba();
        }
    }
}
