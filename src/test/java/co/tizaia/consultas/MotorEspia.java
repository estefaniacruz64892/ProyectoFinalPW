package co.tizaia.consultas;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Motor de prueba que registra cada llamada (contexto exacto y pregunta) y responde con un eco
 * determinista ({@code RESPUESTA a: <pregunta>}). Puede fallar, devolver vacío, demorarse o
 * ejecutar un gancho en medio de la llamada (por ejemplo, cerrar la llave de la sesión).
 */
public class MotorEspia implements MotorRespuesta {

    /** Copia de una llamada al motor. */
    public record Llamada(List<Turno> contexto, String pregunta) {
    }

    private final List<Llamada> llamadas = new CopyOnWriteArrayList<>();
    private volatile boolean fallar;
    private volatile boolean vacio;
    private volatile boolean ocupado;
    private volatile long demoraMs;
    private volatile Runnable gancho;

    @Override
    public String responder(List<Turno> contexto, String pregunta) {
        llamadas.add(new Llamada(List.copyOf(contexto), pregunta));
        Runnable alResponder = gancho;
        if (alResponder != null) {
            alResponder.run();
        }
        if (demoraMs > 0) {
            try {
                Thread.sleep(demoraMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (ocupado) {
            throw new ErrorMotor("saturado", true);
        }
        if (fallar) {
            throw new IllegalStateException("fallo del motor con " + pregunta);
        }
        if (vacio) {
            return "   ";
        }
        return "RESPUESTA a: " + pregunta;
    }

    public List<Llamada> llamadas() {
        return llamadas;
    }

    public Llamada ultima() {
        return llamadas.get(llamadas.size() - 1);
    }

    public void fallar(boolean valor) {
        this.fallar = valor;
    }

    public void ocupado(boolean valor) {
        this.ocupado = valor;
    }

    public void vacio(boolean valor) {
        this.vacio = valor;
    }

    public void demoraMs(long valor) {
        this.demoraMs = valor;
    }

    public void gancho(Runnable valor) {
        this.gancho = valor;
    }

    public void restablecerLlamadas() {
        llamadas.clear();
    }

    public void restablecer() {
        llamadas.clear();
        fallar = false;
        vacio = false;
        ocupado = false;
        demoraMs = 0;
        gancho = null;
    }

    /** Sustituye al motor simulado por el espía en el contexto de pruebas. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuracion {

        @Bean
        @Primary
        public MotorEspia motorEspia() {
            return new MotorEspia();
        }
    }
}
