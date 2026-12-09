package co.tizaia.usuarios;

import co.tizaia.config.PropiedadesTiza;
import co.tizaia.correo.NotificadorCorreo;
import java.time.Duration;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Crea los tokens de correo y programa el envío del enlace (después del commit). El token viaja en
 * el fragmento de la dirección ({@code #t=...}): no llega al servidor al abrir la página, ni a los
 * registros de acceso, ni al encabezado Referer.
 */
@Service
public class EmisorEnlaces {

    public static final Duration VIGENCIA_VERIFICACION = Duration.ofHours(48);
    public static final Duration VIGENCIA_RECUPERACION = Duration.ofMinutes(30);

    private final TokensCorreo tokens;
    private final NotificadorCorreo notificador;
    private final PropiedadesTiza propiedades;

    public EmisorEnlaces(TokensCorreo tokens, NotificadorCorreo notificador, PropiedadesTiza propiedades) {
        this.tokens = tokens;
        this.notificador = notificador;
        this.propiedades = propiedades;
    }

    /** Invalida los enlaces de confirmación pendientes y envía uno nuevo a {@code email}. */
    @Transactional
    public void enviarVerificacion(long usuarioId, String email, String nombre) {
        tokens.invalidarPendientes(usuarioId, TokensCorreo.VERIFICAR);
        TokensCorreo.Emitido t = tokens.crear(usuarioId, TokensCorreo.VERIFICAR, email, VIGENCIA_VERIFICACION);
        String enlace = base() + "/verificar#t=" + t.token();
        String texto = "Hola " + nombre + ",\n\n"
                + "Confirma tu correo en Tiza IA abriendo este enlace:\n\n" + enlace + "\n\n"
                + "El enlace vence en 48 horas. Confirmarlo te permitirá recuperar tu cuenta si olvidas la contraseña.\n"
                + "Si no creaste una cuenta en Tiza IA, ignora este mensaje.\n";
        notificador.enviarTrasCommit(usuarioId, email, "Confirma tu correo en Tiza IA", texto, "confirmación");
    }

    /** Invalida los enlaces de recuperación pendientes y envía uno nuevo a {@code email}. */
    @Transactional
    public void enviarRecuperacion(long usuarioId, String email, String nombre) {
        tokens.invalidarPendientes(usuarioId, TokensCorreo.RECUPERAR);
        TokensCorreo.Emitido t = tokens.crear(usuarioId, TokensCorreo.RECUPERAR, email, VIGENCIA_RECUPERACION);
        String enlace = base() + "/recuperar/nueva#t=" + t.token();
        String texto = "Hola " + nombre + ",\n\n"
                + "Recibimos una solicitud para restablecer la contraseña de tu cuenta en Tiza IA. "
                + "Abre este enlace para elegir una nueva:\n\n" + enlace + "\n\n"
                + "El enlace vence en 30 minutos y sirve una sola vez. Tu historial se conserva.\n"
                + "Si no fuiste tú, ignora este mensaje: tu contraseña no cambia.\n";
        notificador.enviarTrasCommit(usuarioId, email, "Restablece tu contraseña de Tiza IA", texto, "recuperación");
    }

    private String base() {
        String base = propiedades.baseUrl() == null ? "" : propiedades.baseUrl().trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }
}
