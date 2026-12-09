package co.tizaia.pagos;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MvcResult;

/** Ni la llave privada ni los secretos de integridad y eventos aparecen en logs, respuestas ni auditoría. */
@ExtendWith(OutputCaptureExtension.class)
class SecretosAusentesTest extends PruebaPagos {

    private static final List<String> SECRETOS = List.of("prv_test_prueba", "integridad_prueba", "eventos_prueba");

    private static String tx() {
        return "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    @Test
    void recorreTodosLosCaminosSinFiltrarSecretos(CapturedOutput salida) throws Exception {
        List<String> respuestas = new ArrayList<>();
        Sesion s = registrado();

        // Checkout bueno y malo.
        respuestas.add(ClientePrueba.texto(s.cliente().post("/api/pagos/checkout", Map.of("plan", "basico"))));
        respuestas.add(ClientePrueba.texto(s.cliente().post("/api/pagos/checkout", Map.of("plan", "no-existe"))));

        // Webhook: válido, alterado, mal formado, gigante, de otro tipo, referencia desconocida, error de formato.
        long u = usuarioDirecto();
        String ref = crearPagoBasico(u);
        EventoPrueba bueno = new EventoPrueba(ref, MONTO_BASICO).transaccion(tx());
        respuestas.add(ClientePrueba.texto(webhook(bueno.json())));
        respuestas.add(ClientePrueba.texto(webhook(bueno.json(raiz -> raiz.put("timestamp", 1L)))));
        respuestas.add(ClientePrueba.texto(webhook("{no es json")));
        respuestas.add(ClientePrueba.texto(webhook("x".repeat(70_000))));
        respuestas.add(ClientePrueba.texto(webhook(new EventoPrueba("TZ-" + "e".repeat(32), 1).json())));

        // Retorno: aprobado, y todos los fallos de la pasarela.
        String ok = tx();
        String ref2 = crearPagoBasico(s.id());
        WOMPI.transaccion(ok, ref2, MONTO_BASICO, "COP", "APPROVED");
        List<String> ids = new ArrayList<>(List.of(ok));
        for (int estado : new int[] {500, 401, 403}) {
            String id = tx();
            WOMPI.responder(id, estado, "{\"error\":\"" + SECRETOS.get(0) + "\"}");
            ids.add(id);
        }
        String roto = tx();
        WOMPI.responder(roto, 200, "{\"data\":");
        ids.add(roto);
        String gigante = tx();
        WOMPI.gigante(gigante, 200_000);
        ids.add(gigante);
        ids.add("../etc/passwd");
        for (String id : ids) {
            MvcResult r = s.cliente().get("/pagos/resultado?id=" + URLEncoder.encode(id, StandardCharsets.UTF_8));
            respuestas.add(ClientePrueba.texto(r));
        }
        // Evento sin firma: 401 con cuerpo genérico.
        respuestas.add(ClientePrueba.texto(webhook(bueno.json(raiz -> raiz.remove("signature")))));

        for (String secreto : SECRETOS) {
            assertThat(salida.getAll()).as("log: " + secreto.substring(0, 8)).doesNotContain(secreto);
            for (String respuesta : respuestas) {
                assertThat(respuesta).as("respuesta").doesNotContain(secreto);
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE detalle LIKE ? OR email LIKE ?",
                    Integer.class, "%" + secreto + "%", "%" + secreto + "%")).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM evento_pago WHERE transaccion LIKE ? "
                    + "OR checksum LIKE ?", Integer.class, "%" + secreto + "%", "%" + secreto + "%")).isZero();
        }
    }
}
