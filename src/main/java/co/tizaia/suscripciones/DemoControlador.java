package co.tizaia.suscripciones;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.config.ErrorNegocio;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Locale;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoint interno de demostración, SOLO con el perfil {@code demo}: {@code POST /demo/vencer-suscripcion}.
 * Exige origen loopback y la cabecera {@code X-Demo-Clave} igual a {@code tiza.demo.clave}
 * (mínimo 16 caracteres, comparada en tiempo constante). Si la clave no está configurada o es
 * corta, o el origen no es loopback, responde 404 como si no existiera.
 */
@RestController
@Profile("demo")
@RequestMapping("/demo")
public class DemoControlador {

    static final String CABECERA = "X-Demo-Clave";
    static final String MENSAJE_404 = "No encontrado.";

    public record Solicitud(String email) {
    }

    public record Resultado(boolean ok, Instant venceEn) {
    }

    private final ServicioDemoSuscripcion servicio;
    private final PropiedadesDemo propiedades;

    public DemoControlador(ServicioDemoSuscripcion servicio, PropiedadesDemo propiedades) {
        this.servicio = servicio;
        this.propiedades = propiedades;
    }

    @PostMapping("/vencer-suscripcion")
    public Resultado vencer(HttpServletRequest peticion,
                            @RequestHeader(name = CABECERA, required = false) String clave,
                            @RequestBody Solicitud cuerpo) {
        if (!propiedades.claveValida() || !esLoopback(peticion.getRemoteAddr())) {
            throw new ErrorNegocio(HttpStatus.NOT_FOUND, MENSAJE_404);
        }
        if (clave == null || !iguales(clave, propiedades.clave())) {
            throw new ErrorNegocio(HttpStatus.FORBIDDEN, "Clave de demostración incorrecta.");
        }
        String email = cuerpo == null || cuerpo.email() == null ? "" : cuerpo.email().trim().toLowerCase(Locale.ROOT);
        if (email.isEmpty() || email.length() > 254) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, "Indica el correo del usuario.");
        }
        return new Resultado(true, servicio.vencer(email, ServicioAuditoria.ipDe(peticion)));
    }

    /** {@code remoteAddr} es siempre un literal IP: no hay resolución de nombres. */
    static boolean esLoopback(String direccion) {
        if (direccion == null || direccion.isBlank()) {
            return false;
        }
        try {
            return InetAddress.getByName(direccion).isLoopbackAddress();
        } catch (java.net.UnknownHostException | SecurityException e) {
            return false;
        }
    }

    /** Comparación en tiempo constante: se comparan los SHA-256 (mismo largo) con {@code isEqual}. */
    static boolean iguales(String a, String b) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] ha = sha.digest(a.getBytes(StandardCharsets.UTF_8));
            byte[] hb = sha.digest(b.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(ha, hb);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
