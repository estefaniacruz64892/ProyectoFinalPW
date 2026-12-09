package co.tizaia.correo;

/**
 * Envío de correo de texto plano. Las implementaciones lanzan una excepción si el envío falla;
 * quien llama ({@link NotificadorCorreo}) la registra sin incluir el contenido del mensaje.
 */
public interface EnvioCorreo {

    void enviar(String para, String asunto, String texto);
}
