package co.tizaia.auditoria;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Escribe la tabla {@code evento}. Cada evento se guarda en una transacción propia
 * ({@code REQUIRES_NEW}) y SIEMPRE fuera de la transacción de negocio: si hay una
 * sincronización activa, {@link #registrar} espera al commit y {@link #registrarSiempre} a
 * que la transacción termine (commit o rollback). Escribir dentro de ella bloquearía la fila
 * {@code usuario} y chocaría con la llave foránea de {@code evento}.
 *
 * <p>Un fallo de auditoría se registra en el log (solo clase de la excepción) y nunca rompe
 * la petición. Los textos se recortan al largo de su columna. Nunca recibe contraseñas,
 * códigos, llaves ni contenido de consultas: quien llama es responsable del {@code detalle}.
 */
@Service
public class ServicioAuditoria {

    static final int MAX_TIPO = 48;
    static final int MAX_EMAIL = 254;
    static final int MAX_IP = 45;
    static final int MAX_DETALLE = 500;

    private static final Logger log = LoggerFactory.getLogger(ServicioAuditoria.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaccionNueva;
    private final Clock reloj;

    public ServicioAuditoria(JdbcClient jdbc, PlatformTransactionManager gestor, Clock reloj) {
        this.jdbc = jdbc;
        this.transaccionNueva = new TransactionTemplate(gestor);
        this.transaccionNueva.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.reloj = reloj;
    }

    /**
     * Dirección remota de la conexión. Esta clase nunca lee {@code X-Forwarded-For}: detrás de un
     * proxy (Railway) se activa {@code server.forward-headers-strategy=native} y Tomcat reemplaza
     * {@code getRemoteAddr()} solo si la conexión viene de una IP interna de confianza.
     */
    public static String ipDe(HttpServletRequest peticion) {
        return peticion.getRemoteAddr();
    }

    /** Registra el evento solo si la transacción de negocio (si la hay) termina en commit. */
    public void registrar(String tipo, Long usuarioId, String email, String ip, String detalle) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    guardar(tipo, usuarioId, email, ip, detalle);
                }
            });
        } else {
            guardar(tipo, usuarioId, email, ip, detalle);
        }
    }

    /** Registra el evento ya, en su propia transacción, sin esperar a la de negocio (hilos de envío, tareas). */
    public void registrarInmediato(String tipo, Long usuarioId, String email, String ip, String detalle) {
        guardar(tipo, usuarioId, email, ip, detalle);
    }

    /** Registra el evento al terminar la transacción de negocio, con commit o con rollback. */
    public void registrarSiempre(String tipo, Long usuarioId, String email, String ip, String detalle) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int estado) {
                    guardar(tipo, usuarioId, email, ip, detalle);
                }
            });
        } else {
            guardar(tipo, usuarioId, email, ip, detalle);
        }
    }

    private void guardar(String tipo, Long usuarioId, String email, String ip, String detalle) {
        try {
            Timestamp creado = Timestamp.from(reloj.instant());
            String tipoFinal = recortar(tipo == null ? "desconocido" : tipo, MAX_TIPO);
            String emailFinal = recortar(email, MAX_EMAIL);
            String ipFinal = recortar(ip, MAX_IP);
            String detalleFinal = recortar(detalle == null ? "" : detalle, MAX_DETALLE);
            transaccionNueva.executeWithoutResult(estado -> jdbc.sql("""
                    INSERT INTO evento (usuario_id, tipo, email, ip, detalle, creado)
                    VALUES (:usuario, :tipo, :email, :ip, :detalle, :creado)
                    """)
                    .param("usuario", usuarioId, Types.BIGINT)
                    .param("tipo", tipoFinal)
                    .param("email", emailFinal, Types.VARCHAR)
                    .param("ip", ipFinal, Types.VARCHAR)
                    .param("detalle", detalleFinal)
                    .param("creado", creado)
                    .update());
        } catch (RuntimeException e) {
            // Solo la clase: el mensaje podría traer datos del evento.
            log.error("No se pudo registrar el evento de auditoría: {}", e.getClass().getName());
        }
    }

    /** Quita el carácter NUL (PostgreSQL lo rechaza) y recorta sin partir un par sustituto. */
    static String recortar(String texto, int maximo) {
        if (texto == null) {
            return null;
        }
        String limpio = texto.indexOf('\0') >= 0 ? texto.replace("\0", "") : texto;
        if (limpio.length() <= maximo) {
            return limpio;
        }
        int fin = maximo;
        if (Character.isHighSurrogate(limpio.charAt(fin - 1))) {
            fin--;
        }
        return limpio.substring(0, fin);
    }
}
