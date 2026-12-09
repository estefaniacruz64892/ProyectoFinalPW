package co.tizaia.pagos;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Base de las pruebas de pagos: Wompi FALSO en el puerto local (jamás internet), usuarios y pagos creados
 * directo en la base, y constructores de eventos firmados.
 */
abstract class PruebaPagos extends PruebaAcceso {

    static final FalsoWompi WOMPI = new FalsoWompi();
    static final long MONTO_BASICO = 2_000_000L;
    static final long MONTO_AVANZADO = 10_000_000L;

    @DynamicPropertySource
    static void wompiFalso(DynamicPropertyRegistry registro) {
        registro.add("tiza.wompi.api-url", WOMPI::urlApi);
    }

    @Autowired
    protected ConfirmacionPagos confirmacion;

    @BeforeEach
    void limpiarWompiFalso() {
        WOMPI.limpiar();
    }

    /** Cuenta con sesión abierta. */
    protected record Sesion(ClientePrueba cliente, long id, String email) {
    }

    protected Sesion registrado() throws Exception {
        ClientePrueba cliente = cliente();
        ClientePrueba.Cuenta cuenta = cliente.registrar();
        long id = jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, cuenta.email());
        return new Sesion(cliente, id, cuenta.email());
    }

    protected long usuarioDirecto() {
        return jdbc.queryForObject("""
                INSERT INTO usuario (email, nombre, institucion, cargo, password_hash, creado)
                VALUES (?, 'Nombre', 'Institucion', 'Rector', 'hash', ?) RETURNING id
                """, Long.class, ClientePrueba.emailUnico(), Timestamp.from(reloj.instant()));
    }

    /** Inserta un pago pendiente y devuelve su referencia. */
    protected String crearPago(long usuarioId, String plan, long montoCentavos) {
        String referencia = Pago.nuevaReferencia();
        jdbc.update("""
                INSERT INTO pago (usuario_id, plan_codigo, referencia, monto_centavos, moneda, estado, creado, actualizado)
                VALUES (?, ?, ?, ?, 'COP', 'pendiente', ?, ?)
                """, usuarioId, plan, referencia, montoCentavos, Timestamp.from(reloj.instant()),
                Timestamp.from(reloj.instant()));
        return referencia;
    }

    protected String crearPagoBasico(long usuarioId) {
        return crearPago(usuarioId, "basico", MONTO_BASICO);
    }

    protected Map<String, Object> pago(String referencia) {
        return jdbc.queryForMap("SELECT * FROM pago WHERE referencia = ?", referencia);
    }

    protected String estadoPago(String referencia) {
        return (String) pago(referencia).get("estado");
    }

    protected String transaccionPago(String referencia) {
        return (String) pago(referencia).get("transaccion");
    }

    protected int eventosPago(String referencia) {
        return jdbc.queryForObject("SELECT count(*) FROM evento_pago e JOIN pago p ON p.id = e.pago_id "
                + "WHERE p.referencia = ?", Integer.class, referencia);
    }

    protected int contarEventos(String tipo, long usuarioId) {
        return jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = ? AND usuario_id = ?",
                Integer.class, tipo, usuarioId);
    }

    protected int contarEventosPorIp(String tipo, String ip) {
        return jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = ? AND ip = ?",
                Integer.class, tipo, ip);
    }

    protected int suscripcionesActivas(long usuarioId) {
        return jdbc.queryForObject("SELECT count(*) FROM suscripcion WHERE usuario_id = ? AND estado = 'ACTIVA'",
                Integer.class, usuarioId);
    }

    protected int suscripciones(long usuarioId) {
        return jdbc.queryForObject("SELECT count(*) FROM suscripcion WHERE usuario_id = ?",
                Integer.class, usuarioId);
    }

    protected Instant venceEn(long usuarioId) {
        return jdbc.queryForObject("SELECT vence_en FROM suscripcion WHERE usuario_id = ? AND estado = 'ACTIVA'",
                Timestamp.class, usuarioId).toInstant();
    }

    // ------------------------------------------------------------ webhook

    protected MvcResult webhook(String cuerpo, String ip) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post("/api/pagos/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .content(cuerpo.getBytes(StandardCharsets.UTF_8))
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                })).andReturn();
    }

    protected MvcResult webhook(String cuerpo) throws Exception {
        return webhook(cuerpo, ClientePrueba.ipNueva());
    }

    protected int estadoWebhook(String cuerpo) throws Exception {
        return webhook(cuerpo).getResponse().getStatus();
    }

    // ------------------------------------------------------------ URL de checkout

    /** Parámetros de la URL de checkout ya decodificados, en orden. */
    protected static Map<String, String> parametros(String url) {
        Map<String, String> salida = new LinkedHashMap<>();
        String consulta = url.substring(url.indexOf('?') + 1);
        for (String par : consulta.split("&")) {
            int igual = par.indexOf('=');
            salida.put(par.substring(0, igual), URLDecoder.decode(par.substring(igual + 1), StandardCharsets.UTF_8));
        }
        return salida;
    }

    protected static List<String> nombres(String url) {
        return List.copyOf(parametros(url).keySet());
    }
}
