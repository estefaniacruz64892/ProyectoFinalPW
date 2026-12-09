package co.tizaia.usuarios;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Límite de intentos en memoria (contrato técnico, sección 5): 5 fallos por sujeto (correo
 * normalizado, exista o no) y 30 por IP en 15 minutos; registro, 20 por IP por hora. Los
 * contadores de cada {@link Ambito} son independientes.
 *
 * <p>Es una ventana fija que arranca con el primer intento. El intento se RESERVA antes de
 * verificar (así N peticiones simultáneas nunca superan el tope) y quien llama lo libera con
 * {@link Reserva#exito()} o {@link Reserva#liberar()}; si no, cuenta como fallo. Un intento
 * rechazado no suma. Todo ocurre bajo un único cerrojo: son operaciones de microsegundos.
 *
 * <p>Está acotado a {@value #MAX_CLAVES} claves: al llegar al tope se descartan primero las
 * vencidas y luego las más antiguas. Los correos se guardan como SHA-256, nunca en claro.
 * Limitación: el estado es local a la instancia y se pierde al reiniciar.
 */
@Component
public class LimiteIntentos {

    public static final int MAX_CLAVES = 10_000;

    /** Cada ámbito tiene sus propios contadores y topes. */
    public enum Ambito {
        LOGIN(5, 30, Duration.ofMinutes(15)),
        RECUPERACION(5, 30, Duration.ofMinutes(15)),
        /** Verificación de la contraseña actual (cambiar contraseña y emitir código). */
        CUENTA(5, 30, Duration.ofMinutes(15)),
        /** Solo por IP: el sujeto no se usa. */
        REGISTRO(0, 20, Duration.ofHours(1)),
        /** Enlaces de correo (verificar y restablecer): solo por IP; cada intento cuenta, bueno o malo. */
        ENLACE(0, 30, Duration.ofMinutes(15)),
        /** Pedir el enlace de recuperacion: por correo (exista o no) y por IP; cada solicitud cuenta. */
        SOLICITUD_ENLACE(3, 30, Duration.ofMinutes(15)),
        /** Checkouts por usuario (sujeto = id); cada solicitud cuenta, buena o mala. */
        CHECKOUT(10, 200, Duration.ofMinutes(15)),
        /** Consultas a la pasarela desde el retorno, por usuario (sujeto = id). */
        RETORNO(60, 600, Duration.ofMinutes(15)),
        /** Solo por IP: a lo sumo un evento de auditoría de webhook rechazado por minuto. */
        WEBHOOK_RECHAZADO(0, 1, Duration.ofMinutes(1));

        private final int topeSujeto;
        private final int topeIp;
        private final Duration ventana;

        Ambito(int topeSujeto, int topeIp, Duration ventana) {
            this.topeSujeto = topeSujeto;
            this.topeIp = topeIp;
            this.ventana = ventana;
        }
    }

    private enum Tipo { SUJETO, IP }

    private record Clave(Ambito ambito, Tipo tipo, String valor) {
    }

    private static final class Contador {
        private final Instant vence;
        private int cuenta;

        private Contador(Instant vence) {
            this.vence = vence;
        }
    }

    /** Resultado de reservar un intento. */
    public final class Reserva {
        private final Clave claveSujeto;
        private final Contador sujeto;
        private final Contador ip;
        private final boolean permitida;
        private boolean cerrada;

        private Reserva(boolean permitida, Clave claveSujeto, Contador sujeto, Contador ip) {
            this.permitida = permitida;
            this.claveSujeto = claveSujeto;
            this.sujeto = sujeto;
            this.ip = ip;
        }

        /** Falso si se superó el tope: la petición debe responder 429 sin verificar nada. */
        public boolean permitida() {
            return permitida;
        }

        /** El intento tuvo éxito: no cuenta y el contador del sujeto vuelve a cero. */
        public void exito() {
            cerrar(true);
        }

        /** El intento no fue un fallo del usuario (por ejemplo, un error interno): no cuenta. */
        public void liberar() {
            cerrar(false);
        }

        private void cerrar(boolean limpiarSujeto) {
            if (!permitida) {
                return;
            }
            synchronized (LimiteIntentos.this) {
                if (cerrada) {
                    return;
                }
                cerrada = true;
                if (ip != null && ip.cuenta > 0) {
                    ip.cuenta--;
                }
                if (sujeto != null) {
                    if (limpiarSujeto) {
                        // Solo si sigue siendo el mismo contador (no uno nuevo tras vencer).
                        if (claves.get(claveSujeto) == sujeto) {
                            claves.remove(claveSujeto);
                        }
                    } else if (sujeto.cuenta > 0) {
                        sujeto.cuenta--;
                    }
                }
            }
        }
    }

    private final Clock reloj;
    private final Map<Clave, Contador> claves = new LinkedHashMap<>();

    public LimiteIntentos(Clock reloj) {
        this.reloj = reloj;
    }

    /**
     * Reserva un intento.
     *
     * @param sujeto correo normalizado o identificador de cuenta; se ignora en {@link Ambito#REGISTRO}
     * @param ip     dirección remota de la conexión
     */
    public synchronized Reserva reservar(Ambito ambito, String sujeto, String ip) {
        Instant ahora = reloj.instant();
        Clave claveIp = new Clave(ambito, Tipo.IP, ip == null ? "" : ip);
        Clave claveSujeto = ambito.topeSujeto > 0
                ? new Clave(ambito, Tipo.SUJETO, huella(sujeto)) : null;

        Contador contadorIp = vigente(claveIp, ahora);
        Contador contadorSujeto = claveSujeto == null ? null : vigente(claveSujeto, ahora);
        boolean ipLlena = contadorIp != null && contadorIp.cuenta >= ambito.topeIp;
        boolean sujetoLleno = contadorSujeto != null && contadorSujeto.cuenta >= ambito.topeSujeto;
        if (ipLlena || sujetoLleno) {
            return new Reserva(false, null, null, null);
        }

        if (contadorIp == null) {
            contadorIp = crear(claveIp, ahora, ambito);
        }
        contadorIp.cuenta++;
        if (claveSujeto != null) {
            if (contadorSujeto == null) {
                contadorSujeto = crear(claveSujeto, ahora, ambito);
            }
            contadorSujeto.cuenta++;
        }
        return new Reserva(true, claveSujeto, contadorSujeto, contadorIp);
    }

    /** Cantidad de claves guardadas (para pruebas y diagnóstico). */
    public synchronized int tamano() {
        return claves.size();
    }

    private Contador vigente(Clave clave, Instant ahora) {
        Contador c = claves.get(clave);
        if (c != null && !ahora.isBefore(c.vence)) {
            claves.remove(clave);
            return null;
        }
        return c;
    }

    private Contador crear(Clave clave, Instant ahora, Ambito ambito) {
        if (claves.size() >= MAX_CLAVES) {
            hacerSitio(ahora);
        }
        Contador c = new Contador(ahora.plus(ambito.ventana));
        claves.put(clave, c);
        return c;
    }

    /** Descarta las claves vencidas; si no basta, las más antiguas (el mapa conserva el orden de inserción). */
    private void hacerSitio(Instant ahora) {
        claves.values().removeIf(c -> !ahora.isBefore(c.vence));
        Iterator<Contador> it = claves.values().iterator();
        while (claves.size() >= MAX_CLAVES && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    private static String huella(String sujeto) {
        String normalizado = sujeto == null ? "" : sujeto.trim().toLowerCase(Locale.ROOT);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(normalizado.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 es obligatorio en toda JVM.
            throw new IllegalStateException(e);
        }
    }
}
