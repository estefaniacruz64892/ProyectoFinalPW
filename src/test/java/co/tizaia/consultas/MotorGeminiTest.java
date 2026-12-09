package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.tizaia.config.PropiedadesTiza;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Motor Gemini sin Spring, contra un Gemini FALSO local. */
class MotorGeminiTest {

    private static final FalsoGemini FALSO = new FalsoGemini();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LLAVE = "llave-de-prueba-123";

    @AfterAll
    static void cerrar() {
        FALSO.close();
    }

    @BeforeEach
    void limpiar() {
        FALSO.limpiar();
    }

    private static MotorGemini motor() {
        return motor(Duration.ofSeconds(5));
    }

    private static MotorGemini motor(Duration plazo) {
        return new MotorGemini(new PropiedadesTiza.Gemini(LLAVE, "modelo-x", FALSO.urlApi(), 5, 777, 0.3), plazo);
    }

    private static String candidato(String finishReason, String... partes) {
        StringBuilder sb = new StringBuilder("{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[");
        for (int i = 0; i < partes.length; i++) {
            sb.append(i > 0 ? "," : "").append("{\"text\":\"").append(partes[i]).append("\"}");
        }
        sb.append("]}");
        if (finishReason != null) {
            sb.append(",\"finishReason\":\"").append(finishReason).append("\"");
        }
        return sb.append("}]}").toString();
    }

    private static JsonNode cuerpoEnviado() {
        return JSON.readTree(FALSO.ultima().cuerpo());
    }

    @Test
    void envia_la_peticion_correcta() {
        FALSO.responder(200, candidato("STOP", "Hola"));
        List<Turno> contexto = List.of(new Turno("user", "p1"), new Turno("model", "r1"));

        motor().responder(contexto, "p2");

        FalsoGemini.Recibida r = FALSO.ultima();
        assertThat(r.metodo()).isEqualTo("POST");
        assertThat(r.ruta()).isEqualTo("/v1beta/models/modelo-x:generateContent");
        assertThat(r.llave()).isEqualTo(LLAVE);
        assertThat(r.consulta()).isNull();
        assertThat(r.ruta()).doesNotContain(LLAVE);
        JsonNode json = cuerpoEnviado();
        assertThat(json.path("system_instruction").path("parts").get(0).path("text").asString())
                .contains("Colombia", "menores");
        JsonNode contenidos = json.path("contents");
        assertThat(contenidos).hasSize(3);
        assertThat(contenidos.get(0).path("role").asString()).isEqualTo("user");
        assertThat(contenidos.get(0).path("parts").get(0).path("text").asString()).isEqualTo("p1");
        assertThat(contenidos.get(1).path("role").asString()).isEqualTo("model");
        assertThat(contenidos.get(2).path("role").asString()).isEqualTo("user");
        assertThat(contenidos.get(2).path("parts").get(0).path("text").asString()).isEqualTo("p2");
        assertThat(json.path("generationConfig").path("maxOutputTokens").asInt()).isEqualTo(777);
        assertThat(json.path("generationConfig").path("temperature").asDouble()).isEqualTo(0.3);
    }

    @Test
    void devuelve_el_texto_con_el_aviso() {
        FALSO.responder(200, candidato("STOP", "Respuesta útil"));
        String r = motor().responder(List.of(), "pregunta");
        assertThat(r).startsWith("Respuesta útil").endsWith(MotorGemini.AVISO);
    }

    @Test
    void concatena_varias_parts() {
        FALSO.responder(200, candidato("STOP", "Uno ", "dos"));
        assertThat(motor().responder(List.of(), "q")).startsWith("Uno dos");
    }

    @Test
    void bloqueo_del_prompt_da_un_texto_amable() {
        FALSO.responder(200, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");
        assertThat(motor().responder(List.of(), "q")).isEqualTo(MotorGemini.TEXTO_BLOQUEO);
    }

    @Test
    void sin_candidatos_da_un_texto_amable() {
        FALSO.responder(200, "{\"candidates\":[]}");
        assertThat(motor().responder(List.of(), "q")).isEqualTo(MotorGemini.TEXTO_BLOQUEO);
    }

    @Test
    void finishReason_de_seguridad_da_un_texto_amable() {
        FALSO.responder(200, candidato("PROHIBITED_CONTENT", "parcial"));
        assertThat(motor().responder(List.of(), "q")).isEqualTo(MotorGemini.TEXTO_BLOQUEO);
    }

    @Test
    void max_tokens_agrega_la_nota_de_incompleta() {
        FALSO.responder(200, candidato("MAX_TOKENS", "Texto cortado"));
        String r = motor().responder(List.of(), "q");
        assertThat(r).startsWith("Texto cortado").contains(MotorGemini.NOTA_INCOMPLETA).endsWith(MotorGemini.AVISO);
    }

    @Test
    void respuesta_sin_texto_es_error() {
        FALSO.responder(200, candidato("STOP"));
        assertThatThrownBy(() -> motor().responder(List.of(), "q")).isInstanceOf(ErrorMotor.class);
    }

    @Test
    void rechazos_de_credenciales_son_error_no_ocupado() {
        for (int codigo : new int[] {400, 401, 403}) {
            FALSO.responder(codigo, "{\"error\":{\"message\":\"API key not valid\"}}");
            assertThatThrownBy(() -> motor().responder(List.of(), "secreto-del-usuario"))
                    .isInstanceOfSatisfying(ErrorMotor.class, e -> {
                        assertThat(e.ocupado()).isFalse();
                        assertThat(e.getMessage()).doesNotContain(LLAVE).doesNotContain("secreto-del-usuario");
                    });
        }
    }

    @Test
    void saturacion_429_y_503_son_ocupado() {
        for (int codigo : new int[] {429, 503}) {
            FALSO.responder(codigo, "{}");
            assertThatThrownBy(() -> motor().responder(List.of(), "q"))
                    .isInstanceOfSatisfying(ErrorMotor.class, e -> assertThat(e.ocupado()).isTrue());
        }
    }

    @Test
    void error_500_no_es_ocupado() {
        FALSO.responder(500, "{}");
        assertThatThrownBy(() -> motor().responder(List.of(), "q"))
                .isInstanceOfSatisfying(ErrorMotor.class, e -> assertThat(e.ocupado()).isFalse());
    }

    @Test
    void timeout_es_error() {
        FALSO.responder(200, candidato("STOP", "tarde"));
        FALSO.retardoMs(2_000);
        assertThatThrownBy(() -> motor(Duration.ofMillis(300)).responder(List.of(), "q"))
                .isInstanceOf(ErrorMotor.class);
    }

    @Test
    void json_invalido_es_error() {
        FALSO.responder(200, "esto no es json {");
        assertThatThrownBy(() -> motor().responder(List.of(), "q")).isInstanceOf(ErrorMotor.class);
    }

    @Test
    void respuesta_gigante_es_error() {
        FALSO.responder(200, "{\"x\":\"" + "a".repeat(MotorGemini.MAX_RESPUESTA + 10) + "\"}");
        assertThatThrownBy(() -> motor().responder(List.of(), "q")).isInstanceOf(ErrorMotor.class);
    }

    @Test
    void descarta_el_model_inicial_y_fusiona_turnos_repetidos() {
        FALSO.responder(200, candidato("STOP", "ok"));
        List<Turno> contexto = List.of(
                new Turno("model", "huérfano"),
                new Turno("user", "a"), new Turno("user", "b"),
                new Turno("model", "c"), new Turno("model", "d"),
                new Turno("user", "e"));

        motor().responder(contexto, "f");

        JsonNode contenidos = cuerpoEnviado().path("contents");
        assertThat(contenidos).hasSize(3);
        assertThat(contenidos.get(0).path("role").asString()).isEqualTo("user");
        assertThat(contenidos.get(0).path("parts").get(0).path("text").asString()).isEqualTo("a\n\nb");
        assertThat(contenidos.get(1).path("role").asString()).isEqualTo("model");
        assertThat(contenidos.get(1).path("parts").get(0).path("text").asString()).isEqualTo("c\n\nd");
        assertThat(contenidos.get(2).path("role").asString()).isEqualTo("user");
        assertThat(contenidos.get(2).path("parts").get(0).path("text").asString()).isEqualTo("e\n\nf");
        assertThat(FALSO.ultima().cuerpo()).doesNotContain("huérfano");
    }

    @Test
    void rechaza_configuraciones_inseguras() {
        assertThatThrownBy(() -> new MotorGemini(new PropiedadesTiza.Gemini(LLAVE, "m", "http://ejemplo.com/v1", 5, 10, 0.1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MotorGemini(new PropiedadesTiza.Gemini(LLAVE, "m/../x", "https://ejemplo.com", 5, 10, 0.1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MotorGemini(new PropiedadesTiza.Gemini(" ", "m", "https://ejemplo.com", 5, 10, 0.1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toString_no_muestra_la_llave() {
        PropiedadesTiza.Gemini g = new PropiedadesTiza.Gemini(LLAVE, "m", "https://ejemplo.com", 5, 10, 0.1);
        assertThat(g.toString()).doesNotContain(LLAVE);
        assertThat(new MotorGemini(g).toString()).doesNotContain(LLAVE);
    }
}
