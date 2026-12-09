package co.tizaia.suscripciones;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** {@code GET /api/planes}: publico, solo activos, por precio, con la forma del contrato. */
class PlanesApiTest extends PruebaAcceso {

    private static List<String> codigos(JsonNode cuerpo) {
        List<String> codigos = new ArrayList<>();
        for (JsonNode p : cuerpo.get("planes")) {
            codigos.add(p.get("codigo").asString());
        }
        return codigos;
    }

    @Test
    void anonimoVeLosPlanesActivosPorPrecio() throws Exception {
        MvcResult r = cliente().get("/api/planes");
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode cuerpo = ClientePrueba.json(r);
        assertThat(codigos(cuerpo)).containsExactly("basico", "avanzado");
        JsonNode basico = cuerpo.get("planes").get(0);
        assertThat(basico.propertyNames()).containsExactlyInAnyOrder("codigo", "nombre", "descripcion",
                "precio_cop");
        assertThat(basico.get("nombre").asString()).isEqualTo("Plan Básico");
        assertThat(basico.get("precio_cop").asLong()).isEqualTo(20000);
        assertThat(cuerpo.get("planes").get(1).get("precio_cop").asLong()).isEqualTo(100000);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("precioCop", "activo");
    }

    @Test
    void conSesionDaLoMismo() throws Exception {
        ClientePrueba nav = cliente();
        nav.registrar();
        MvcResult r = nav.get("/api/planes");
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(codigos(ClientePrueba.json(r))).containsExactly("basico", "avanzado");
    }

    @Test
    void ocultaLosInactivosYOrdenaPorPrecio() throws Exception {
        jdbc.update("INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) VALUES "
                + "('barato_prueba', 'Barato', 'Mas barato', 5000, true), "
                + "('oculto_prueba', 'Oculto', 'Inactivo', 1, false)");
        try {
            assertThat(codigos(ClientePrueba.json(cliente().get("/api/planes"))))
                    .containsExactly("barato_prueba", "basico", "avanzado");
            // La vista /planes usa la misma fuente.
            String html = ClientePrueba.texto(cliente().get("/planes"));
            assertThat(html).contains("Barato").doesNotContain("Oculto");
        } finally {
            jdbc.update("DELETE FROM plan WHERE codigo IN ('barato_prueba', 'oculto_prueba')");
        }
    }
}
