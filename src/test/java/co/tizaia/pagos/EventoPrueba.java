package co.tizaia.pagos;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Constructor de eventos de Wompi firmados con una implementación INDEPENDIENTE de la de producción
 * (recorre un mapa y concatena). Permite alterar cualquier parte DESPUÉS de firmar.
 */
final class EventoPrueba {

    static final String SECRETO_EVENTOS = "eventos_prueba";
    static final String SECRETO_INTEGRIDAD = "integridad_prueba";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    String referencia;
    String transaccion = "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    long montoCentavos;
    String moneda = "COP";
    String estado = "APPROVED";
    String ambiente = "test";
    String tipo = "transaction.updated";
    long timestamp = 1_700_000_000L;
    String secreto = SECRETO_EVENTOS;
    List<String> propiedades = new ArrayList<>(
            List.of("transaction.id", "transaction.status", "transaction.amount_in_cents"));

    EventoPrueba(String referencia, long montoCentavos) {
        this.referencia = referencia;
        this.montoCentavos = montoCentavos;
    }

    EventoPrueba transaccion(String id) {
        this.transaccion = id;
        return this;
    }

    EventoPrueba estado(String nuevo) {
        this.estado = nuevo;
        return this;
    }

    /** Árbol completo y firmado, listo para alterar. */
    Map<String, Object> arbol() {
        Map<String, Object> tx = new LinkedHashMap<>();
        tx.put("id", transaccion);
        tx.put("created_at", "2026-12-01T10:00:00.000Z");
        tx.put("amount_in_cents", montoCentavos);
        tx.put("reference", referencia);
        tx.put("currency", moneda);
        tx.put("status", estado);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("transaction", tx);
        Map<String, Object> firma = new LinkedHashMap<>();
        firma.put("properties", new ArrayList<>(propiedades));
        firma.put("checksum", checksum(data, propiedades, timestamp, secreto));
        Map<String, Object> raiz = new LinkedHashMap<>();
        raiz.put("event", tipo);
        raiz.put("data", data);
        raiz.put("environment", ambiente);
        raiz.put("signature", firma);
        raiz.put("timestamp", timestamp);
        raiz.put("sent_at", "2026-12-01T10:00:01.000Z");
        return raiz;
    }

    /** JSON válido y firmado. */
    String json() {
        return JSON.writeValueAsString(arbol());
    }

    /** JSON firmado y luego alterado por {@code alteracion}. */
    String json(Consumer<Map<String, Object>> alteracion) {
        Map<String, Object> raiz = arbol();
        alteracion.accept(raiz);
        return JSON.writeValueAsString(raiz);
    }

    byte[] bytes() {
        return json().getBytes(StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> mapa(Object nodo) {
        return (Map<String, Object>) nodo;
    }

    static Map<String, Object> transaccionDe(Map<String, Object> raiz) {
        return mapa(mapa(raiz.get("data")).get("transaction"));
    }

    static Map<String, Object> firmaDe(Map<String, Object> raiz) {
        return mapa(raiz.get("signature"));
    }

    static String checksum(Map<String, Object> data, List<String> propiedades, long timestamp, String secreto) {
        StringBuilder base = new StringBuilder();
        for (String ruta : propiedades) {
            Object actual = data;
            for (String segmento : ruta.split("\\.")) {
                actual = mapa(actual).get(segmento);
            }
            base.append(actual);
        }
        base.append(timestamp).append(secreto);
        return sha256(base.toString());
    }

    static String sha256(String texto) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
