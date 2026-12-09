package co.tizaia.correo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MODO DESARROLLO: sin SMTP configurado, escribe el correo completo en el log para poder seguir
 * los enlaces a mano. Por diseño el log contiene el enlace con su token: no usar en producción.
 */
public class EnvioCorreoConsola implements EnvioCorreo {

    private static final Logger log = LoggerFactory.getLogger(EnvioCorreoConsola.class);

    @Override
    public void enviar(String para, String asunto, String texto) {
        log.warn("[CORREO DE DESARROLLO, SIN SMTP] Para: {} | Asunto: {}\n{}", para, asunto, texto);
    }
}
