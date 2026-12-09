package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Memoria por caso: contexto exacto, tope de 20, independencia y continuidad tras salir y volver a entrar. */
class ConsultasMemoriaTest extends PruebaConsultas {

    private static Turno u(String texto) {
        return new Turno("user", texto);
    }

    private static Turno m(String pregunta) {
        return new Turno("model", "RESPUESTA a: " + pregunta);
    }

    /** Hilo esperado tras las preguntas dadas: user, model, user, model... */
    private static List<Turno> hiloDe(List<String> preguntas) {
        List<Turno> hilo = new ArrayList<>();
        for (String pregunta : preguntas) {
            hilo.add(u(pregunta));
            hilo.add(m(pregunta));
        }
        return hilo;
    }

    private static List<String> preguntas(int desde, int hasta) {
        List<String> lista = new ArrayList<>();
        for (int i = desde; i <= hasta; i++) {
            lista.add("P" + i);
        }
        return lista;
    }

    private void enviar(Persona p, long casoId, String texto) throws Exception {
        estado(p.nav().post("/api/casos/" + casoId + "/mensajes", texto(texto)), 200);
    }

    @Test
    void cadaLlamadaRecibeElContextoExactoYLaPregunta() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "P1");
        assertThat(motor.llamadas().get(0).contexto()).isEmpty();
        assertThat(motor.llamadas().get(0).pregunta()).isEqualTo("P1");

        enviar(p, casoId, "P2");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(List.of("P1")));
        assertThat(motor.ultima().pregunta()).isEqualTo("P2");

        enviar(p, casoId, "P3");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(List.of("P1", "P2")));
        assertThat(motor.ultima().pregunta()).isEqualTo("P3");
    }

    @Test
    void elContextoSeLimitaALosUltimos20MensajesEnOrden() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "P1");
        for (int i = 2; i <= 14; i++) {
            enviar(p, casoId, "P" + i);
        }
        assertThat(motor.llamadas()).hasSize(14);
        for (int i = 1; i <= 14; i++) {
            // Antes de la pregunta i hay 2 * (i - 1) mensajes; el motor ve a lo sumo 20.
            assertThat(motor.llamadas().get(i - 1).contexto()).hasSize(Math.min(2 * (i - 1), 20));
        }
        // Para P14 hay 26 previos: se ven los 20 últimos (de P4 a P13), en orden.
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(preguntas(4, 13)));
        assertThat(motor.ultima().pregunta()).isEqualTo("P14");
        // Y el caso conserva todo el hilo.
        assertThat(abrir(p, casoId).get("mensajes")).hasSize(28);
    }

    @Test
    void regenerarUsaElContextoAnteriorALaUltimaPreguntaConElMismoTope() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "P1");
        for (int i = 2; i <= 13; i++) {
            enviar(p, casoId, "P" + i);
        }
        motor.restablecer();
        estado(p.nav().post("/api/casos/" + casoId + "/regenerar", Map.of()), 200);
        // Hay 26 mensajes; antes de la última pregunta (P13) hay 24 y se ven los 20 últimos: P3 a P12.
        assertThat(motor.ultima().pregunta()).isEqualTo("P13");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(preguntas(3, 12)));
        assertThat(abrir(p, casoId).get("mensajes")).hasSize(26);
    }

    @Test
    void cadaCasoTieneSuPropiaMemoria() throws Exception {
        Persona p = suscrita();
        Persona otro = suscrita();
        long a = crearCaso(p, "A1");
        long b = crearCaso(p, "B1");
        long c = crearCaso(otro, "C1");

        enviar(p, a, "A2");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(List.of("A1")));
        enviar(p, b, "B2");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(List.of("B1")));
        enviar(otro, c, "C2");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(List.of("C1")));
        enviar(p, a, "A3");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(List.of("A1", "A2")));
        enviar(p, b, "B3");
        assertThat(motor.ultima().contexto()).containsExactlyElementsOf(hiloDe(List.of("B1", "B2")));

        assertThat(hilo(p, a)).containsExactly("user:A1", "model:RESPUESTA a: A1", "user:A2",
                "model:RESPUESTA a: A2", "user:A3", "model:RESPUESTA a: A3");
    }

    @Test
    void laConversacionContinuaTrasSalirYVolverAEntrar() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        long casoId = crearCaso(p, "Antes de salir 1");
        enviar(p, casoId, "Antes de salir 2");

        estado(nav.logout(), 200);
        estado(nav.get("/api/casos/" + casoId), 401);
        estado(nav.login(p.cuenta().email(), p.cuenta().password()), 200);

        enviar(p, casoId, "Después de volver");
        assertThat(motor.ultima().contexto())
                .containsExactlyElementsOf(hiloDe(List.of("Antes de salir 1", "Antes de salir 2")));
        assertThat(hilo(p, casoId)).hasSize(6).first().isEqualTo("user:Antes de salir 1");

        // También desde un navegador distinto, con otra sesión y otra DEK en memoria.
        ClientePrueba otro = cliente();
        estado(otro.login(p.cuenta().email(), p.cuenta().password()), 200);
        estado(otro.post("/api/casos/" + casoId + "/regenerar", Map.of()), 200);
        assertThat(motor.ultima().pregunta()).isEqualTo("Después de volver");
        assertThat(motor.ultima().contexto()).hasSize(4);
    }
}
