package co.tizaia.correo;

import co.tizaia.config.PropiedadesTiza;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * Elige el envío de correo: la API HTTPS de Brevo si hay {@code tiza.correo.brevo-api-key}; si no,
 * SMTP si hay {@code spring.mail.host}; si no, la consola (solo desarrollo).
 */
@Configuration
public class ConfiguracionCorreo {

    private static final Logger log = LoggerFactory.getLogger(ConfiguracionCorreo.class);

    @Bean
    public EnvioCorreo envioCorreo(ObjectProvider<JavaMailSender> enviador, PropiedadesTiza propiedades,
                                   @Value("${spring.mail.host:}") String host,
                                   @Value("${spring.mail.username:}") String usuario,
                                   @Value("${tiza.correo.brevo-api-key:}") String llaveBrevo,
                                   @Value("${tiza.correo.brevo-api-url:" + EnvioCorreoBrevoApi.URL_PREDETERMINADA + "}")
                                   String urlBrevo) {
        if (llaveBrevo != null && !llaveBrevo.isBlank()) {
            log.info("Correo saliente por la API HTTPS de Brevo.");
            return new EnvioCorreoBrevoApi(urlBrevo, llaveBrevo, propiedades.correo().remitente());
        }
        JavaMailSender sender = enviador.getIfAvailable();
        if (host == null || host.isBlank() || sender == null) {
            log.warn("Sin SMTP: los enlaces de correo se escriben en el log; solo para desarrollo local.");
            return new EnvioCorreoConsola();
        }
        String remitente = propiedades.correo().remitente();
        if (remitente == null || remitente.isBlank()) {
            remitente = usuario;
        }
        return new EnvioCorreoSmtp(sender, remitente);
    }

    /** Un hilo de envío con cola acotada: si se llena, el envío falla y queda en la auditoría. */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor ejecutorCorreo() {
        ThreadPoolExecutor ejecutor = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(200), r -> {
                    Thread hilo = new Thread(r, "envio-correo");
                    hilo.setDaemon(true);
                    return hilo;
                }, new ThreadPoolExecutor.AbortPolicy());
        return ejecutor;
    }

    /** Ejecutor que usa {@link NotificadorCorreo}: el de envío, o el hilo actual si no es asíncrono. */
    @Bean
    public Executor ejecutorNotificaciones(ThreadPoolExecutor ejecutorCorreo, PropiedadesTiza propiedades) {
        return propiedades.correo().asincrono() ? ejecutorCorreo : Runnable::run;
    }
}
