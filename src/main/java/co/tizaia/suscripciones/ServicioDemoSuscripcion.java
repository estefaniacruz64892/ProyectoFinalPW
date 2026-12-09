package co.tizaia.suscripciones;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.usuarios.RepositorioUsuarios;
import co.tizaia.usuarios.Usuario;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Solo perfil {@code demo}: deja vencida la suscripción de un usuario para demostrar el impago.
 * Pone {@code vence_en = ahora} y NO toca el estado: así se ve que la vigencia la decide
 * {@code vence_en} aunque la tarea de vencimiento todavía no haya corrido.
 */
@Service
@Profile("demo")
public class ServicioDemoSuscripcion {

    /** Tipo de evento de auditoría de esta operación. */
    public static final String EVENTO = TipoEvento.SUSCRIPCION_VENCIDA_DEMO;

    private final RepositorioUsuarios usuarios;
    private final RepositorioSuscripciones suscripciones;
    private final ServicioAuditoria auditoria;
    private final Clock reloj;

    public ServicioDemoSuscripcion(RepositorioUsuarios usuarios, RepositorioSuscripciones suscripciones,
                                   ServicioAuditoria auditoria, Clock reloj) {
        this.usuarios = usuarios;
        this.suscripciones = suscripciones;
        this.auditoria = auditoria;
        this.reloj = reloj;
    }

    /** @return el nuevo {@code vence_en} */
    @Transactional
    public Instant vencer(String email, String ip) {
        long usuarioId = usuarios.idPorEmail(email)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.NOT_FOUND, "No existe un usuario con ese correo."));
        Usuario usuario = usuarios.findByIdParaActualizar(usuarioId)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.NOT_FOUND, "No existe un usuario con ese correo."));
        Suscripcion suscripcion = suscripciones.findActivaParaActualizar(usuarioId)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.CONFLICT, "El usuario no tiene una suscripción activa."));
        Instant ahora = reloj.instant();
        // El CHECK exige vence_en > inicio.
        if (!suscripcion.getInicio().isBefore(ahora)) {
            suscripcion.ajustarInicio(ahora.minus(Duration.ofSeconds(1)));
        }
        suscripcion.extender(ahora);
        suscripciones.saveAndFlush(suscripcion);
        auditoria.registrar(EVENTO, usuarioId, usuario.getEmail(), ip,
                "plan=" + suscripcion.getPlanCodigo() + "; vence=" + ahora + "; solo demo");
        return ahora;
    }
}
