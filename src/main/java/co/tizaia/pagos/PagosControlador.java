package co.tizaia.pagos;

import static co.tizaia.usuarios.SesionPeticion.cuentaDe;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.usuarios.LimiteIntentos;
import co.tizaia.usuarios.Permiso;
import co.tizaia.usuarios.Permisos;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/pagos/checkout} (sesión, {@code pago.realizar}, CSRF) y {@code POST /api/pagos/webhook}
 * (público y sin CSRF: lo protege la firma del evento). Es fino: la lógica está en {@link ServicioPagos}
 * y {@link ConfirmacionPagos}.
 */
@RestController
public class PagosControlador {

    /** Tope del cuerpo del webhook. */
    static final int MAX_CUERPO = 64 * 1024;

    static final String MENSAJE_FIRMA = "La firma del evento no es válida.";

    /** Cuerpo de {@code POST /api/pagos/checkout}. */
    public record SolicitudPlan(String plan) {
    }

    /** Respuesta del checkout. */
    public record UrlCheckout(String url) {
    }

    /** Respuesta del webhook. */
    public record Ok(boolean ok) {
    }

    private final ServicioPagos servicio;
    private final ConfirmacionPagos confirmacion;
    private final PasarelaPago pasarela;
    private final ServicioAuditoria auditoria;
    private final LimiteIntentos limite;

    public PagosControlador(ServicioPagos servicio, ConfirmacionPagos confirmacion, PasarelaPago pasarela,
                            ServicioAuditoria auditoria, LimiteIntentos limite) {
        this.servicio = servicio;
        this.confirmacion = confirmacion;
        this.pasarela = pasarela;
        this.auditoria = auditoria;
        this.limite = limite;
    }

    @PostMapping("/api/pagos/checkout")
    @Permiso(Permisos.PAGO_REALIZAR)
    public UrlCheckout checkout(@RequestBody(required = false) SolicitudPlan cuerpo, HttpServletRequest peticion) {
        String plan = cuerpo == null ? null : cuerpo.plan();
        return new UrlCheckout(servicio.iniciarCheckout(cuentaDe(peticion), plan, ServicioAuditoria.ipDe(peticion)));
    }

    /**
     * El cuerpo se lee a mano y acotado (en vez de {@code @RequestBody byte[]}, que lee todo sin tope):
     * se revisa {@code Content-Length} y además la lectura misma se corta al pasar el límite, de modo que
     * una transferencia {@code chunked} o un {@code Content-Length} mentiroso tampoco agotan la memoria.
     */
    @PostMapping("/api/pagos/webhook")
    public Ok webhook(HttpServletRequest peticion) {
        if (!pasarela.eventosConfigurados()) {
            throw new ErrorNegocio(HttpStatus.SERVICE_UNAVAILABLE, ServicioPagos.MENSAJE_SIN_LLAVES);
        }
        String ip = ServicioAuditoria.ipDe(peticion);
        byte[] cuerpo = leerAcotado(peticion);

        Optional<EventoVerificado> verificado;
        try {
            verificado = pasarela.verificarEvento(cuerpo);
        } catch (EventoMalFormado e) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        if (verificado.isEmpty()) {
            rechazar(ip);
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, MENSAJE_FIRMA);
        }
        EventoVerificado evento = verificado.get();
        if (evento.transaccion() != null) {
            // Un error interno sube como 500 (sin detalles) para que la pasarela reintente.
            confirmacion.confirmar(EventoPago.WEBHOOK, evento.transaccion(), null, evento.checksum(), ip);
        }
        // Firma válida: 200 aunque la referencia no exista o el evento no sea de transacción,
        // para que la pasarela no reintente algo que no tiene arreglo.
        return new Ok(true);
    }

    /** Audita el rechazo como mucho una vez por IP por minuto, para que no se pueda inundar la tabla. */
    private void rechazar(String ip) {
        if (limite.reservar(LimiteIntentos.Ambito.WEBHOOK_RECHAZADO, null, ip).permitida()) {
            auditoria.registrar(TipoEvento.WEBHOOK_RECHAZADO, null, null, ip,
                    "Firma inválida, ambiente distinto de pruebas o propiedades insuficientes");
        }
    }

    private static byte[] leerAcotado(HttpServletRequest peticion) {
        if (peticion.getContentLengthLong() > MAX_CUERPO) {
            throw demasiadoGrande();
        }
        try (InputStream entrada = peticion.getInputStream()) {
            ByteArrayOutputStream salida = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int leidos;
            while ((leidos = entrada.read(buffer)) != -1) {
                if (salida.size() + leidos > MAX_CUERPO) {
                    throw demasiadoGrande();
                }
                salida.write(buffer, 0, leidos);
            }
            return salida.toByteArray();
        } catch (IOException e) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, "No se pudo leer el cuerpo de la solicitud.");
        }
    }

    private static ErrorNegocio demasiadoGrande() {
        return new ErrorNegocio(HttpStatus.CONTENT_TOO_LARGE, "El cuerpo supera el tamaño permitido.");
    }
}
