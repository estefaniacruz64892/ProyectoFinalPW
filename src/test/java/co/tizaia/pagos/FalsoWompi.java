package co.tizaia.pagos;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Wompi falso: un HttpServer del JDK en el puerto local. Las pruebas NUNCA llaman a internet.
 * Responde {@code GET /v1/transactions/{id}} según lo configurado y anota cada petición.
 */
final class FalsoWompi implements AutoCloseable {

    /** Qué responder a una ruta. */
    private record Respuesta(int estado, byte[] cuerpo, String ubicacion, long retardoMs) {
    }

    private final HttpServer servidor;
    private final Map<String, Respuesta> respuestas = new ConcurrentHashMap<>();
    private final List<String> autorizaciones = new CopyOnWriteArrayList<>();
    private final List<String> rutas = new CopyOnWriteArrayList<>();
    private final AtomicInteger peticiones = new AtomicInteger();

    FalsoWompi() {
        try {
            servidor = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo iniciar el Wompi falso", e);
        }
        servidor.createContext("/", this::atender);
        servidor.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread hilo = new Thread(r, "wompi-falso");
            hilo.setDaemon(true);
            return hilo;
        }));
        servidor.start();
    }

    /** Base de la API, como la pide {@code tiza.wompi.api-url}. */
    String urlApi() {
        return "http://127.0.0.1:" + servidor.getAddress().getPort() + "/v1";
    }

    int peticiones() {
        return peticiones.get();
    }

    List<String> autorizaciones() {
        return autorizaciones;
    }

    List<String> rutas() {
        return rutas;
    }

    void limpiar() {
        respuestas.clear();
        autorizaciones.clear();
        rutas.clear();
        peticiones.set(0);
    }

    /** Transacción válida en el formato de Wompi. */
    void transaccion(String id, String referencia, long montoCentavos, String moneda, String estado) {
        String json = "{\"data\":{\"id\":\"" + id + "\",\"reference\":\"" + referencia
                + "\",\"amount_in_cents\":" + montoCentavos + ",\"currency\":\"" + moneda
                + "\",\"status\":\"" + estado + "\"}}";
        responder(id, 200, json);
    }

    void responder(String id, int estado, String cuerpo) {
        respuestas.put("/v1/transactions/" + id,
                new Respuesta(estado, cuerpo.getBytes(StandardCharsets.UTF_8), null, 0));
    }

    void redirigir(String id, String destino) {
        respuestas.put("/v1/transactions/" + id, new Respuesta(302, new byte[0], destino, 0));
    }

    /** Responde la transacción tras una espera (para probar el plazo). */
    void conRetardo(String id, long retardoMs, String cuerpo) {
        respuestas.put("/v1/transactions/" + id,
                new Respuesta(200, cuerpo.getBytes(StandardCharsets.UTF_8), null, retardoMs));
    }

    void gigante(String id, int bytes) {
        StringBuilder sb = new StringBuilder("{\"data\":{\"relleno\":\"");
        sb.append("x".repeat(bytes)).append("\"}}");
        responder(id, 200, sb.toString());
    }

    private void atender(HttpExchange intercambio) throws IOException {
        try (intercambio) {
            peticiones.incrementAndGet();
            String ruta = intercambio.getRequestURI().getPath();
            rutas.add(ruta);
            String autorizacion = intercambio.getRequestHeaders().getFirst("Authorization");
            autorizaciones.add(autorizacion == null ? "" : autorizacion);
            Respuesta r = respuestas.get(ruta);
            if (r == null) {
                intercambio.sendResponseHeaders(404, -1);
                return;
            }
            if (r.retardoMs() > 0) {
                try {
                    Thread.sleep(r.retardoMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            intercambio.getResponseHeaders().add("Content-Type", "application/json");
            if (r.ubicacion() != null) {
                intercambio.getResponseHeaders().add("Location", r.ubicacion());
            }
            if (r.cuerpo().length == 0) {
                intercambio.sendResponseHeaders(r.estado(), -1);
                return;
            }
            intercambio.sendResponseHeaders(r.estado(), r.cuerpo().length);
            try (OutputStream salida = intercambio.getResponseBody()) {
                salida.write(r.cuerpo());
            } catch (IOException ignorada) {
                // El cliente cortó la descarga (respuesta gigante): es lo esperado.
            }
        }
    }

    @Override
    public void close() {
        servidor.stop(0);
    }
}
