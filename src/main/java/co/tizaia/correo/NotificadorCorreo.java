package co.tizaia.correo;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Envía correos DESPUÉS del commit de la transacción en curso (si no hay transacción, de inmediato),
 * por el ejecutor configurado. Un fallo no rompe la petición: se anota en el log (solo la clase de la
 * excepción, sin el mensaje ni el token) y en la auditoría como {@code correo.fallido}.
 */
@Service
public class NotificadorCorreo {

    private static final Logger log = LoggerFactory.getLogger(NotificadorCorreo.class);

    private final EnvioCorreo envio;
    private final Executor ejecutor;
    private final ServicioAuditoria auditoria;

    public NotificadorCorreo(EnvioCorreo envio, Executor ejecutorNotificaciones, ServicioAuditoria auditoria) {
        this.envio = envio;
        this.ejecutor = ejecutorNotificaciones;
        this.auditoria = auditoria;
    }

    /**
     * @param usuarioId dueño del correo, para la auditoría
     * @param tipo      etiqueta corta del mensaje ("verificación", "recuperación"), sin datos sensibles
     */
    public void enviarTrasCommit(long usuarioId, String para, String asunto, String texto, String tipo) {
        Runnable tarea = () -> despachar(usuarioId, para, asunto, texto, tipo);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    despacharSeguro(tarea, usuarioId, para, tipo);
                }
            });
        } else {
            despacharSeguro(tarea, usuarioId, para, tipo);
        }
    }

    private void despacharSeguro(Runnable tarea, long usuarioId, String para, String tipo) {
        try {
            ejecutor.execute(tarea);
        } catch (RejectedExecutionException e) {
            fallo(usuarioId, para, tipo, e);
        }
    }

    private void despachar(long usuarioId, String para, String asunto, String texto, String tipo) {
        try {
            envio.enviar(para, asunto, texto);
        } catch (RuntimeException e) {
            fallo(usuarioId, para, tipo, e);
        }
    }

    private void fallo(long usuarioId, String para, String tipo, Exception e) {
        // Solo la clase: el mensaje de la excepcion podria traer el contenido del correo.
        log.error("No se pudo enviar el correo de {}: {}", tipo, e.getClass().getName());
        auditoria.registrarInmediato(TipoEvento.CORREO_FALLIDO, usuarioId, para, null,
                "No se pudo enviar el correo de " + tipo);
    }
}
