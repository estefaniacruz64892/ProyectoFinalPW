package co.tizaia.consultas;

import co.tizaia.config.PropiedadesTiza;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Elige el motor de respuestas: Gemini si hay llave; si no, el simulado. */
@Configuration(proxyBeanMethods = false)
public class ConfiguracionMotor {

    private static final Logger log = LoggerFactory.getLogger(ConfiguracionMotor.class);

    @Bean
    public MotorRespuesta motorRespuesta(PropiedadesTiza propiedades) {
        return seleccionar(propiedades.gemini());
    }

    static MotorRespuesta seleccionar(PropiedadesTiza.Gemini gemini) {
        if (gemini != null && gemini.configurado()) {
            log.info("Motor de respuestas: Gemini, modelo {}", gemini.modelo());
            return new MotorGemini(gemini);
        }
        log.warn("Sin TIZA_GEMINI_API_KEY: respuestas simuladas.");
        return new MotorSimulado();
    }
}
