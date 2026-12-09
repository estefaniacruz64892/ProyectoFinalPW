package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.config.PropiedadesTiza;
import co.tizaia.vistas.AtributosGlobales;
import org.junit.jupiter.api.Test;

/** Selección del motor según la llave de Gemini y atributo global de las vistas. */
class ConfiguracionMotorTest {

    private static final String URL = "https://generativelanguage.googleapis.com/v1beta";

    @Test
    void sin_llave_usa_el_motor_simulado() {
        for (String llave : new String[] {null, "", "   "}) {
            MotorRespuesta m = ConfiguracionMotor.seleccionar(new PropiedadesTiza.Gemini(llave, "m", URL, 30, 2048, 0.3));
            assertThat(m).isInstanceOf(MotorSimulado.class);
        }
    }

    @Test
    void con_llave_usa_gemini() {
        MotorRespuesta m = ConfiguracionMotor.seleccionar(new PropiedadesTiza.Gemini("k", "m", URL, 30, 2048, 0.3));
        assertThat(m).isInstanceOf(MotorGemini.class);
    }

    @Test
    void ia_real_solo_con_gemini() {
        assertThat(new AtributosGlobales(new MotorSimulado()).iaReal()).isFalse();
        assertThat(new AtributosGlobales(new MotorGemini(new PropiedadesTiza.Gemini("k", "m", URL, 30, 2048, 0.3)))
                .iaReal()).isTrue();
    }
}
