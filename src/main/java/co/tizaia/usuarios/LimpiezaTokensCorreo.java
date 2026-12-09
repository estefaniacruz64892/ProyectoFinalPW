package co.tizaia.usuarios;

import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Borra a diario los tokens de correo vencidos hace más de 7 días. */
@Component
public class LimpiezaTokensCorreo {

    static final Duration RETENCION = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(LimpiezaTokensCorreo.class);

    private final TokensCorreo tokens;
    private final Clock reloj;

    public LimpiezaTokensCorreo(TokensCorreo tokens, Clock reloj) {
        this.tokens = tokens;
        this.reloj = reloj;
    }

    @Scheduled(cron = "0 30 3 * * *")
    public void limpiar() {
        try {
            int borrados = purgar();
            if (borrados > 0) {
                log.info("Tokens de correo vencidos borrados: {}", borrados);
            }
        } catch (RuntimeException e) {
            log.error("No se pudieron borrar los tokens de correo vencidos: {}", e.getClass().getName());
        }
    }

    /** Borra los vencidos antes de hoy menos la retención; devuelve cuántos. */
    public int purgar() {
        return tokens.purgarVencidosAntes(reloj.instant().minus(RETENCION));
    }
}
