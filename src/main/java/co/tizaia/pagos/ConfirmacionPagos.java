package co.tizaia.pagos;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.suscripciones.ServicioSuscripciones;
import co.tizaia.usuarios.RepositorioUsuarios;
import co.tizaia.usuarios.Usuario;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Confirma un pago a partir de UNA transacción de la pasarela (retorno del usuario o webhook firmado).
 * Es transaccional e idempotente.
 *
 * <p>Orden de trabajo, todo en una transacción:
 * <ol>
 *   <li>bloquea el pago por referencia ({@code PESSIMISTIC_WRITE}): retorno, webhook y reintentos se serializan;</li>
 *   <li>webhook: inserta primero el checksum con {@code ON CONFLICT DO NOTHING}; si ya existía, es un
 *       duplicado y no hace nada;</li>
 *   <li>referencia desconocida o pago de otro usuario (retorno): {@code pago.inconsistente}, sin efecto;</li>
 *   <li>monto, moneda o ambiente distintos: {@code pago.inconsistente} y NO activa;</li>
 *   <li>{@code APPROVED}: el pago pasa a aprobado, guarda la transacción y activa la suscripción en
 *       esta misma transacción. Si la activación falla todo se revierte, incluido {@code evento_pago},
 *       y el reintento de la pasarela puede completarse;</li>
 *   <li>{@code DECLINED|VOIDED|ERROR}: rechazado (sin guardar la transacción); {@code PENDING}: no cambia nada.</li>
 * </ol>
 * {@code aprobado} es terminal. Un aprobado posterior a un rechazo sí activa. Otra transacción aprobada
 * sobre un pago ya aprobado, o una transacción que ya pertenece a otro pago, se audita y no activa.
 *
 * <p>Límite declarado: la referencia no siempre va dentro de lo que firma la pasarela. Un evento
 * auténtico con la referencia alterada se neutraliza porque la transacción es única por pago y el
 * checksum no se procesa dos veces, y porque se exigen monto, moneda y dueño; la referencia es
 * además impredecible (128 bits).
 */
@Service
public class ConfirmacionPagos {

    /** Resultado de una confirmación. */
    public enum Estado { APROBADO, RECHAZADO, PENDIENTE, NO_ENCONTRADO, INCONSISTENTE, DUPLICADO }

    /** {@code planCodigo} y {@code referencia} solo vienen cuando se identificó el pago del usuario. */
    public record Resultado(Estado estado, String planCodigo, String referencia) {
    }

    static final String MONEDA = "COP";

    private static final int MAX_ESTADO = 32;

    private final RepositorioPagos pagos;
    private final RepositorioEventosPago eventos;
    private final RepositorioUsuarios usuarios;
    private final ServicioSuscripciones suscripciones;
    private final ServicioAuditoria auditoria;
    private final Clock reloj;

    public ConfirmacionPagos(RepositorioPagos pagos, RepositorioEventosPago eventos, RepositorioUsuarios usuarios,
                             ServicioSuscripciones suscripciones, ServicioAuditoria auditoria, Clock reloj) {
        this.pagos = pagos;
        this.eventos = eventos;
        this.usuarios = usuarios;
        this.suscripciones = suscripciones;
        this.auditoria = auditoria;
        this.reloj = reloj;
    }

    /**
     * @param origen          {@link EventoPago#WEBHOOK} o {@link EventoPago#RETORNO}
     * @param transaccion     la transacción tal como la informa la pasarela
     * @param usuarioEsperado dueño exigido (retorno) o {@code null} (webhook)
     * @param checksum        checksum del webhook, en minúsculas, o {@code null} (retorno)
     * @param ip              dirección de origen, solo para la auditoría; puede ser {@code null}
     */
    @Transactional
    public Resultado confirmar(String origen, TransaccionPasarela transaccion, Long usuarioEsperado,
                               String checksum, String ip) {
        if (transaccion == null || transaccion.id() == null || transaccion.referencia() == null
                || !WompiPasarela.ID.matcher(transaccion.id()).matches()
                || !Pago.REFERENCIA.matcher(transaccion.referencia()).matches()) {
            return desconocido(origen, usuarioEsperado, ip, "datos de la transacción no válidos");
        }
        Instant ahora = reloj.instant();
        String estadoPasarela = recortar(transaccion.estado());

        Optional<Pago> encontrado = pagos.findByReferenciaParaActualizar(transaccion.referencia());
        if (checksum != null) {
            Long pagoId = encontrado.map(Pago::getId).orElse(null);
            if (eventos.insertarSiNoExiste(pagoId, origen, checksum, transaccion.id(), estadoPasarela, ahora) == 0) {
                return new Resultado(Estado.DUPLICADO, null, null);
            }
        }
        if (encontrado.isEmpty()) {
            return desconocido(origen, usuarioEsperado, ip, "referencia desconocida");
        }
        Pago pago = encontrado.get();
        if (usuarioEsperado != null && pago.getUsuarioId() != usuarioEsperado) {
            // Se trata como inexistente: no se revela que el pago existe.
            return desconocido(origen, usuarioEsperado, ip, "pago de otro usuario");
        }
        if (!WompiPasarela.AMBIENTE_PRUEBAS.equals(transaccion.ambiente()) || !MONEDA.equals(transaccion.moneda())
                || !pago.getMoneda().equals(transaccion.moneda())
                || transaccion.montoCentavos() != pago.getMontoCentavos()) {
            return inconsistente(origen, pago, ip, "monto, moneda o ambiente distintos");
        }

        boolean cambio;
        Estado resultado;
        switch (nvl(transaccion.estado())) {
            case "APPROVED" -> {
                if (pago.estaAprobado()) {
                    if (transaccion.id().equals(pago.getTransaccion())) {
                        return resultado(Estado.APROBADO, pago);
                    }
                    inconsistente(origen, pago, ip, "otra transacción aprobada sobre un pago ya aprobado");
                    return resultado(Estado.APROBADO, pago);
                }
                Optional<Pago> otro = pagos.findByTransaccion(transaccion.id());
                if (otro.isPresent() && !otro.get().getId().equals(pago.getId())) {
                    return inconsistente(origen, pago, ip, "transacción ya usada por otro pago");
                }
                pago.aprobar(transaccion.id(), ahora);
                pagos.saveAndFlush(pago);
                // Misma transacción: si falla, el pago vuelve a su estado anterior y el reintento sirve.
                suscripciones.activarPagado(pago.getUsuarioId(), pago.getPlanCodigo(), ip);
                auditoria.registrar(TipoEvento.PAGO_APROBADO, pago.getUsuarioId(), emailDe(pago.getUsuarioId()), ip,
                        detalle(origen, pago, null));
                cambio = true;
                resultado = Estado.APROBADO;
            }
            case "DECLINED", "VOIDED", "ERROR" -> {
                resultado = Estado.RECHAZADO;
                if (Pago.PENDIENTE.equals(pago.getEstado())) {
                    pago.rechazar(ahora);
                    pagos.saveAndFlush(pago);
                    auditoria.registrar(TipoEvento.PAGO_RECHAZADO, pago.getUsuarioId(),
                            emailDe(pago.getUsuarioId()), ip, detalle(origen, pago, null));
                    cambio = true;
                } else {
                    // Rechazado de nuevo: sin cambios. Aprobado es terminal: un rechazo posterior no lo toca.
                    cambio = false;
                }
            }
            default -> {
                // PENDING (o un estado que no se conoce): el pago sigue como está.
                cambio = false;
                resultado = Estado.PENDIENTE;
            }
        }
        // El retorno solo deja rastro cuando algo cambia, para que recargar la página no llene la tabla.
        if (cambio && checksum == null) {
            eventos.insertarSiNoExiste(pago.getId(), origen, null, transaccion.id(), estadoPasarela, ahora);
        }
        return resultado(resultado, pago);
    }

    private static Resultado resultado(Estado estado, Pago pago) {
        return new Resultado(estado, pago.getPlanCodigo(), pago.getReferencia());
    }

    /** Sin pago utilizable: se audita y no tiene efecto. */
    private Resultado desconocido(String origen, Long usuarioId, String ip, String motivo) {
        auditoria.registrarSiempre(TipoEvento.PAGO_INCONSISTENTE, usuarioId, null, ip,
                "origen=" + origen + "; " + motivo);
        return new Resultado(Estado.NO_ENCONTRADO, null, null);
    }

    private Resultado inconsistente(String origen, Pago pago, String ip, String motivo) {
        auditoria.registrarSiempre(TipoEvento.PAGO_INCONSISTENTE, pago.getUsuarioId(), emailDe(pago.getUsuarioId()),
                ip, detalle(origen, pago, motivo));
        return new Resultado(Estado.INCONSISTENTE, pago.getPlanCodigo(), pago.getReferencia());
    }

    private static String detalle(String origen, Pago pago, String motivo) {
        return "pago=" + pago.getId() + "; plan=" + pago.getPlanCodigo() + "; origen=" + origen
                + (motivo == null ? "" : "; " + motivo);
    }

    private String emailDe(long usuarioId) {
        return usuarios.findById(usuarioId).map(Usuario::getEmail).orElse(null);
    }

    private static String nvl(String valor) {
        return valor == null ? "" : valor;
    }

    private static String recortar(String estado) {
        String limpio = nvl(estado);
        return limpio.length() <= MAX_ESTADO ? limpio : limpio.substring(0, MAX_ESTADO);
    }
}
