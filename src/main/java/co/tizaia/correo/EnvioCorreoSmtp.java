package co.tizaia.correo;

import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/** Envío real por SMTP (texto plano, UTF-8). */
public class EnvioCorreoSmtp implements EnvioCorreo {

    private final JavaMailSender enviador;
    private final String remitente;

    /** {@code remitente} puede ser vacío: se usa entonces el usuario SMTP. */
    public EnvioCorreoSmtp(JavaMailSender enviador, String remitente) {
        this.enviador = enviador;
        this.remitente = remitente == null ? "" : remitente.trim();
    }

    @Override
    public void enviar(String para, String asunto, String texto) {
        try {
            MimeMessage mensaje = enviador.createMimeMessage();
            MimeMessageHelper ayudante = new MimeMessageHelper(mensaje, false, StandardCharsets.UTF_8.name());
            if (!remitente.isEmpty()) {
                ayudante.setFrom(remitente);
            }
            ayudante.setTo(para);
            ayudante.setSubject(asunto);
            ayudante.setText(texto, false);
            enviador.send(mensaje);
        } catch (jakarta.mail.MessagingException e) {
            throw new IllegalStateException("No se pudo armar el correo.", e);
        }
    }
}
