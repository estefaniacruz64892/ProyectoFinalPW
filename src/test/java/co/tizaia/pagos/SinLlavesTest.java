package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

/** Sin llaves de Wompi (pasarela sin configurar): 503 claro, nada se guarda y el retorno avisa. */
class SinLlavesTest extends PruebaPagos {

    @MockitoBean
    private PasarelaPago pasarela;

    @Test
    void elCheckoutDa503ConMensajeClaroYNoCreaPago() throws Exception {
        Sesion s = registrado();
        MvcResult r = s.cliente().post("/api/pagos/checkout", Map.of("plan", "basico"));
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        assertThat(ClientePrueba.json(r).get("error").asString())
                .isEqualTo("Los pagos no están configurados en este equipo.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pago WHERE usuario_id = ?", Integer.class, s.id()))
                .isZero();
    }

    @Test
    void unPlanInvalidoSigueDando400AunqueNoHayaLlaves() throws Exception {
        Sesion s = registrado();
        assertThat(s.cliente().post("/api/pagos/checkout", Map.of("plan", "no-existe")).getResponse().getStatus())
                .isEqualTo(400);
    }

    @Test
    void elWebhookDa503SinSecretos() throws Exception {
        long u = usuarioDirecto();
        String ref = crearPagoBasico(u);
        MvcResult r = webhook(new EventoPrueba(ref, MONTO_BASICO).json());
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        assertThat(ClientePrueba.json(r).get("error").asString())
                .isEqualTo("Los pagos no están configurados en este equipo.");
        assertThat(estadoPago(ref)).isEqualTo("pendiente");
    }

    @Test
    void elRetornoConIdAvisaYOfreceElFormulario() throws Exception {
        Sesion s = registrado();
        MvcResult r = s.cliente().get("/pagos/resultado?id=tx-123-456");
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.texto(r)).contains("Los pagos no están configurados en este equipo.",
                "Id de transacción de Wompi");
    }
}
