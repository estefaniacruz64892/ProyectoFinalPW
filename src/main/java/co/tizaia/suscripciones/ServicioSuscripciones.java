package co.tizaia.suscripciones;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.usuarios.RepositorioUsuarios;
import co.tizaia.usuarios.Usuario;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Activa o renueva suscripciones (contrato técnico, sección 7).
 *
 * <p>Mes calendario en {@code America/Bogota} (sin horario de verano): se suma un mes a la fecha
 * y hora locales y, si el día no existe, se usa el último del mes con la hora conservada
 * (31 ene 10:00 pasa a 28 feb 10:00). El cálculo parte del vencimiento actual, así que renovar
 * desde el 28 de febrero da el 28 de marzo: el 31 original no se recupera.
 */
@Service
public class ServicioSuscripciones {

    /** Zona con la que se calculan los meses calendario. */
    public static final ZoneId ZONA = ZoneId.of("America/Bogota");

    static final String RENOVADA = "renovada";
    static final String NUEVA = "nueva";
    static final String CAMBIO_DE_PLAN = "cambio de plan";
    static final String VENCIDA = "vencida";

    private final RepositorioUsuarios usuarios;
    private final RepositorioPlanes planes;
    private final RepositorioSuscripciones suscripciones;
    private final ServicioAuditoria auditoria;
    private final Clock reloj;

    public ServicioSuscripciones(RepositorioUsuarios usuarios, RepositorioPlanes planes,
                                 RepositorioSuscripciones suscripciones, ServicioAuditoria auditoria,
                                 Clock reloj) {
        this.usuarios = usuarios;
        this.planes = planes;
        this.suscripciones = suscripciones;
        this.auditoria = auditoria;
        this.reloj = reloj;
    }

    /** Un mes calendario después de {@code desde}, en hora de Bogotá. */
    public static Instant masUnMes(Instant desde) {
        return ZonedDateTime.ofInstant(desde, ZONA).plusMonths(1).toInstant();
    }

    /**
     * Deja al usuario con una suscripción vigente al plan indicado. Bloquea la fila del usuario
     * (así se serializa con otra activación y con la tarea de vencimiento) y participa en la
     * transacción de quien llama (REQUIRED), por ejemplo la del pago.
     *
     * @param ip dirección de origen para la auditoría; puede ser {@code null}
     * @throws ErrorNegocio 400 si el plan no existe o está inactivo; 404 si no existe el usuario
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Suscripcion activar(long usuarioId, String planCodigo, String ip) {
        return activarInterno(usuarioId, planCodigo, ip, true);
    }

    /**
     * Igual que {@link #activar} pero NO exige que el plan siga activo: lo usa la confirmación de un
     * pago ya cobrado, que debe activarse aunque el plan se haya desactivado entre el checkout y la
     * confirmación. El plan sí debe existir (la llave foránea de {@code pago} lo garantiza).
     *
     * @throws ErrorNegocio 400 si el plan no existe; 404 si no existe el usuario
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Suscripcion activarPagado(long usuarioId, String planCodigo, String ip) {
        return activarInterno(usuarioId, planCodigo, ip, false);
    }

    private Suscripcion activarInterno(long usuarioId, String planCodigo, String ip, boolean exigirActivo) {
        Usuario usuario = usuarios.findByIdParaActualizar(usuarioId)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.NOT_FOUND, "No encontramos la cuenta."));
        String codigo = planCodigo == null ? "" : planCodigo;
        Optional<Plan> plan = exigirActivo ? planes.findByCodigoAndActivoTrue(codigo) : planes.findById(codigo);
        plan.orElseThrow(() -> new ErrorNegocio(HttpStatus.BAD_REQUEST,
                "El plan no existe o no está disponible."));
        // El reloj se lee con el bloqueo ya tomado: una activación que espera usa su hora real.
        Instant ahora = reloj.instant();

        Optional<Suscripcion> existente = suscripciones.findActivaParaActualizar(usuarioId);
        Suscripcion resultado;
        String tipo;
        String canceladaPlan = null;
        Instant canceladaVencia = null;
        String motivoCancelacion = null;
        if (existente.isPresent() && existente.get().getVenceEn().isAfter(ahora)
                && existente.get().getPlanCodigo().equals(codigo)) {
            resultado = existente.get();
            resultado.extender(masUnMes(resultado.getVenceEn()));
            tipo = RENOVADA;
        } else {
            if (existente.isPresent()) {
                boolean vigente = existente.get().getVenceEn().isAfter(ahora);
                canceladaPlan = existente.get().getPlanCodigo();
                canceladaVencia = existente.get().getVenceEn();
                existente.get().cancelar(ahora);
                // El índice único parcial no admite dos ACTIVA: la cancelación va a la base antes del insert.
                suscripciones.saveAndFlush(existente.get());
                tipo = vigente ? CAMBIO_DE_PLAN : NUEVA;
                motivoCancelacion = vigente ? CAMBIO_DE_PLAN : VENCIDA;
            } else {
                tipo = NUEVA;
            }
            resultado = new Suscripcion(usuarioId, codigo, ahora, masUnMes(ahora));
        }
        resultado = suscripciones.saveAndFlush(resultado);
        // Rastro completo: lo que cierra esta activación se audita igual que lo cierra la tarea de vencimiento.
        if (motivoCancelacion != null) {
            auditoria.registrar(TipoEvento.SUSCRIPCION_CANCELADA, usuarioId, usuario.getEmail(), ip,
                    "plan=" + canceladaPlan + "; vencio=" + canceladaVencia + "; " + motivoCancelacion);
        }
        auditoria.registrar(TipoEvento.SUSCRIPCION_ACTIVADA, usuarioId, usuario.getEmail(), ip,
                "plan=" + codigo + "; vence=" + resultado.getVenceEn() + "; " + tipo);
        return resultado;
    }
}
