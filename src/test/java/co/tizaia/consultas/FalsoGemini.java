package co.tizaia.consultas;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** Gemini falso: HttpServer del JDK en loopback. Las pruebas NUNCA llaman a internet. */
final class FalsoGemini implements AutoCloseable {

    /** Petición recibida (cuerpo y cabecera de la llave, sin interpretar). */
    record Recibida(String metodo, String ruta, String consulta, String llave, String cuerpo) {
    }

    private final HttpServer servidor;
    private final List<Recibida> recibidas = new CopyOnWriteArrayList<>();
    private volatile int estado = 200;
    private volatile String cuerpo = "{}";
    private volatile long retardoMs;

    FalsoGemini() {
        try {
            servidor = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo iniciar el Gemini falso", e);
        }
        servidor.createContext("/", this::atender);
        servidor.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread hilo = new Thread(r, "gemini-falso");
            hilo.setDaemon(true);
            return hilo;
        }));
        servidor.start();
    }

    String urlApi() {
        return "http://127.0.0.1:" + servidor.getAddress().getPort() + "/v1beta";
    }

    void responder(int estado, String cuerpo) {
        this.estado = estado;
        this.cuerpo = cuerpo;
    }

    void retardoMs(long valor) {
        this.retardoMs = valor;
    }

    List<Recibida> recibidas() {
        return recibidas;
    }

    Recibida ultima() {
        return recibidas.get(recibidas.size() - 1);
    }

    void limpiar() {
        recibidas.clear();
        estado = 200;
        cuerpo = "{}";
        retardoMs = 0;
    }

    private void atender(HttpExchange intercambio) throws IOException {
        try (intercambio) {
            String entrada = new String(intercambio.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String llave = intercambio.getRequestHeaders().getFirst("x-goog-api-key");
            recibidas.add(new Recibida(intercambio.getRequestMethod(), intercambio.getRequestURI().getPath(),
                    intercambio.getRequestURI().getQuery(), llave == null ? "" : llave, entrada));
            if (retardoMs > 0) {
                try {
                    Thread.sleep(retardoMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            byte[] salida = cuerpo.getBytes(StandardCharsets.UTF_8);
            intercambio.getResponseHeaders().add("Content-Type", "application/json");
            intercambio.sendResponseHeaders(estado, salida.length);
            try (OutputStream out = intercambio.getResponseBody()) {
                out.write(salida);
            } catch (IOException ignorada) {
                // El cliente cortó la conexión (plazo vencido): es lo esperado.
            }
        }
    }

    @Override
    public void close() {
        servidor.stop(0);
    }
}
