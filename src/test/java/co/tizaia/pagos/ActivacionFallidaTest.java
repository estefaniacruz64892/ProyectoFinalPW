package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.suscripciones.ServicioSuscripciones;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;

/** Si activar falla, todo se revierte (pago, evento_pago, auditoría) y el reintento funciona. */
class ActivacionFallidaTest extends PruebaPagos {

    @MockitoSpyBean
    private ServicioSuscripciones suscripcionesEspia;

    private static String tx() {
        return "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private void fallarAlActivar() {
        doThrow(new IllegalStateException("secreto-que-no-debe-salir"))
                .when(suscripcionesEspia).activarPagado(anyLong(), anyString(), any());
    }

    @Test
    void siActivarFallaElWebhookDa500YNoQuedaNadaYElReintentoSirve() throws Exception {
        long u = usuarioDirecto();
        String ref = crearPagoBasico(u);
        String cuerpo = new EventoPrueba(ref, MONTO_BASICO).transaccion(tx()).json();
        fallarAlActivar();

        MvcResult r = webhook(cuerpo);

        assertThat(r.getResponse().getStatus()).isEqualTo(500);
        assertThat(ClientePrueba.texto(r)).doesNotContain("secreto-que-no-debe-salir", "IllegalState");
        assertThat(estadoPago(ref)).isEqualTo("pendiente");
        assertThat(transaccionPago(ref)).isNull();
        assertThat(eventosPago(ref)).isZero();
        assertThat(suscripciones(u)).isZero();
        assertThat(contarEventos("pago.aprobado", u)).isZero();
        assertThat(contarEventos("suscripcion.activada", u)).isZero();
        // El checksum tampoco quedó registrado: ningún evento_pago con esa transacción.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento_pago WHERE transaccion = ?", Integer.class,
                transaccionDe(cuerpo))).isZero();

        // La pasarela reintenta el mismo evento: ahora sí.
        reset(suscripcionesEspia);
        MvcResult reintento = webhook(cuerpo);
        assertThat(reintento.getResponse().getStatus()).isEqualTo(200);
        assertThat(estadoPago(ref)).isEqualTo("aprobado");
        assertThat(suscripcionesActivas(u)).isEqualTo(1);
        assertThat(eventosPago(ref)).isEqualTo(1);
        assertThat(contarEventos("pago.aprobado", u)).isEqualTo(1);
    }

    private static String transaccionDe(String cuerpo) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"id\":\"(tx-[^\"]+)\"").matcher(cuerpo);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    @Test
    void siActivarFallaElRetornoMuestraPendienteYNoQuedaNada() throws Exception {
        Sesion s = registrado();
        String ref = crearPagoBasico(s.id());
        String id = tx();
        WOMPI.transaccion(id, ref, MONTO_BASICO, "COP", "APPROVED");
        fallarAlActivar();

        MvcResult r = s.cliente().get("/pagos/resultado?id=" + id);

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String html = ClientePrueba.texto(r);
        assertThat(html).contains("Confirmando tu pago").doesNotContain("secreto-que-no-debe-salir");
        assertThat(estadoPago(ref)).isEqualTo("pendiente");
        assertThat(transaccionPago(ref)).isNull();
        assertThat(eventosPago(ref)).isZero();
        assertThat(suscripciones(s.id())).isZero();

        reset(suscripcionesEspia);
        assertThat(ClientePrueba.texto(s.cliente().get("/pagos/resultado?id=" + id)))
                .contains("¡Tu plan está activo!");
        assertThat(suscripcionesActivas(s.id())).isEqualTo(1);
    }

    @Test
    void unRechazoNoNecesitaActivarNada() throws Exception {
        long u = usuarioDirecto();
        String ref = crearPagoBasico(u);
        fallarAlActivar();
        assertThat(webhook(new EventoPrueba(ref, MONTO_BASICO).transaccion(tx()).estado("DECLINED").json())
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(estadoPago(ref)).isEqualTo("rechazado");
    }
}
