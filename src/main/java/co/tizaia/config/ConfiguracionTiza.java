package co.tizaia.config;

import co.tizaia.cripto.LlaveServidor;
import co.tizaia.cripto.ServicioCripto;
import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.suscripciones.PropiedadesDemo;
import co.tizaia.suscripciones.PropiedadesVencimiento;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Beans transversales: reloj inyectable, propiedades {@code tiza.*}, criptografía y tareas programadas. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties({PropiedadesTiza.class, PropiedadesVencimiento.class, PropiedadesDemo.class})
public class ConfiguracionTiza {

    /** Costo de BCrypt para las contraseñas (contrato técnico, sección 5). */
    public static final int COSTO_BCRYPT = 12;

    /** Reloj UTC. Nada debe llamar a {@code Instant.now()} sin pasar por aqui. */
    @Bean
    public Clock reloj() {
        return Clock.systemUTC();
    }

    @Bean
    public ServicioCripto servicioCripto() {
        return new ServicioCripto();
    }

    /** Llave de respaldo del servidor; si falta o es inválida, la aplicación no arranca. */
    @Bean
    public LlaveServidor llaveServidor(PropiedadesTiza propiedades) {
        return LlaveServidor.desdeBase64(propiedades.respaldo().llave());
    }

    /** PBKDF2 con 600.000 iteraciones: no se reduce en producción. */
    @Bean
    public ServicioLlaves servicioLlaves(ServicioCripto cripto, LlaveServidor servidor) {
        return new ServicioLlaves(cripto, servidor);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(COSTO_BCRYPT);
    }
}
