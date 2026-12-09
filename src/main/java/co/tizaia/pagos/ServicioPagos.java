package co.tizaia.pagos;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.config.PropiedadesTiza;
import co.tizaia.suscripciones.Plan;
import co.tizaia.suscripciones.RepositorioPlanes;
import co.tizaia.usuarios.CuentaActual;
import co.tizaia.usuarios.LimiteIntentos;
import co.tizaia.usuarios.Roles;
import java.time.Clock;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inicio del pago: valida el plan, fija monto y referencia en el servidor, guarda el pago pendiente y
 * devuelve la dirección del checkout. Nada de lo que decide el cobro viene del navegador.
 */
@Service
public class ServicioPagos {

    static final String MENSAJE_ADMIN = "La cuenta de administración no necesita un plan.";
    static final String MENSAJE_SIN_LLAVES = "Los pagos no están configurados en este equipo.";
    static final String MENSAJE_PLAN = "El plan no existe o no está disponible.";
    static final String MENSAJE_LIMITE = "Demasiados intentos de pago. Espera unos minutos e intenta de nuevo.";

    private static final Pattern CODIGO_PLAN = Pattern.compile("^[a-z0-9_-]{1,32}$");
    private static final long CENTAVOS_POR_PESO = 100L;

    private final RepositorioPagos pagos;
    private final RepositorioPlanes planes;
    private final PasarelaPago pasarela;
    private final LimiteIntentos limite;
    private final ServicioAuditoria auditoria;
    private final PropiedadesTiza propiedades;
    private final Clock reloj;

    public ServicioPagos(RepositorioPagos pagos, RepositorioPlanes planes, PasarelaPago pasarela,
                         LimiteIntentos limite, ServicioAuditoria auditoria, PropiedadesTiza propiedades,
                         Clock reloj) {
        this.pagos = pagos;
        this.planes = planes;
        this.pasarela = pasarela;
        this.limite = limite;
        this.auditoria = auditoria;
        this.propiedades = propiedades;
        this.reloj = reloj;
    }

    /**
     * @return dirección del checkout alojado
     * @throws ErrorNegocio 409 administrador; 429 demasiados checkouts; 400 plan inexistente, inactivo o sin
     *                      precio; 503 pagos sin configurar
     */
    @Transactional
    public String iniciarCheckout(CuentaActual cuenta, String planCodigo, String ip) {
        if (Roles.ADMIN.equals(cuenta.rol())) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, MENSAJE_ADMIN);
        }
        // Cada solicitud cuenta (buena o mala) y la reserva no se libera: es un tope de creación de pagos.
        if (!limite.reservar(LimiteIntentos.Ambito.CHECKOUT, String.valueOf(cuenta.id()), ip).permitida()) {
            throw new ErrorNegocio(HttpStatus.TOO_MANY_REQUESTS, MENSAJE_LIMITE);
        }
        if (planCodigo == null || !CODIGO_PLAN.matcher(planCodigo).matches()) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_PLAN);
        }
        Plan plan = planes.findByCodigoAndActivoTrue(planCodigo)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_PLAN));
        if (plan.getPrecioCop() <= 0) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_PLAN);
        }
        if (!pasarela.configurada()) {
            throw new ErrorNegocio(HttpStatus.SERVICE_UNAVAILABLE, MENSAJE_SIN_LLAVES);
        }
        long montoCentavos;
        try {
            montoCentavos = Math.multiplyExact(plan.getPrecioCop(), CENTAVOS_POR_PESO);
        } catch (ArithmeticException e) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_PLAN);
        }

        String referencia = Pago.nuevaReferencia();
        Pago pago = pagos.saveAndFlush(new Pago(cuenta.id(), plan.getCodigo(), referencia, montoCentavos,
                ConfirmacionPagos.MONEDA, reloj.instant()));
        String url = pasarela.urlCheckout(new SolicitudCheckout(referencia, montoCentavos, ConfirmacionPagos.MONEDA,
                urlRetorno()));
        // Sin la referencia en el detalle: es lo que une un evento de la pasarela con un pago.
        auditoria.registrar(TipoEvento.PAGO_CREADO, cuenta.id(), cuenta.email(), ip,
                "pago=" + pago.getId() + "; plan=" + plan.getCodigo() + "; monto_centavos=" + montoCentavos);
        return url;
    }

    private String urlRetorno() {
        String base = propiedades.baseUrl() == null ? "" : propiedades.baseUrl().trim().replaceAll("/+$", "");
        return base + "/pagos/resultado";
    }
}
