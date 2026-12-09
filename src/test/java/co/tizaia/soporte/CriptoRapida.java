package co.tizaia.soporte;

import co.tizaia.cripto.LlaveServidor;
import co.tizaia.cripto.LlavesRapidas;
import co.tizaia.cripto.ServicioCripto;
import co.tizaia.cripto.ServicioLlaves;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Sustituye PBKDF2 (1.000 iteraciones) y BCrypt (costo 4, el minimo) por versiones baratas para
 * que las pruebas de acceso sean rapidas. {@code AccesoRealTest} NO la importa y usa los beans reales.
 */
@TestConfiguration(proxyBeanMethods = false)
public class CriptoRapida {

    @Bean
    @Primary
    ServicioLlaves llavesRapidas(ServicioCripto cripto, LlaveServidor servidor) {
        return LlavesRapidas.crear(cripto, servidor);
    }

    @Bean
    @Primary
    PasswordEncoder encoderRapido() {
        return new BCryptPasswordEncoder(4);
    }
}
