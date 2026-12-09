package co.tizaia.usuarios;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Tokens de un solo uso que viajan en los enlaces del correo. El token son 32 bytes aleatorios en
 * Base64URL sin relleno; en la base solo queda su SHA-256, así que una copia de la base no sirve
 * para armar un enlace. Usa el mismo {@code JdbcClient} y por tanto la transacción en curso.
 */
@Component
public class TokensCorreo {

    public static final String VERIFICAR = "verificar";
    public static final String RECUPERAR = "recuperar";

    static final int BYTES_TOKEN = 32;
    private static final Pattern FORMATO = Pattern.compile("^[A-Za-z0-9_-]{43}$");

    /** Fila de {@code token_correo} (sin el hash). */
    public record Fila(long id, long usuarioId, String tipo, String email, Instant vence, Instant usado) {
    }

    /** Token recién creado; el texto solo existe aquí y en el correo. */
    public record Emitido(String token, Instant vence) {
        @Override
        public String toString() {
            return "Emitido[***]";
        }
    }

    private final JdbcClient jdbc;
    private final Clock reloj;
    private final SecureRandom azar = new SecureRandom();

    public TokensCorreo(JdbcClient jdbc, Clock reloj) {
        this.jdbc = jdbc;
        this.reloj = reloj;
    }

    /** Crea un token; no invalida los anteriores (quien llama decide). */
    public Emitido crear(long usuarioId, String tipo, String email, Duration vigencia) {
        byte[] crudo = new byte[BYTES_TOKEN];
        azar.nextBytes(crudo);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(crudo);
        Arrays.fill(crudo, (byte) 0);
        Instant ahora = reloj.instant();
        Instant vence = ahora.plus(vigencia);
        jdbc.sql("""
                INSERT INTO token_correo (usuario_id, tipo, hash, email, creado, vence)
                VALUES (:usuario, :tipo, :hash, :email, :creado, :vence)
                """)
                .param("usuario", usuarioId)
                .param("tipo", tipo)
                .param("hash", huella(token))
                .param("email", email)
                .param("creado", Timestamp.from(ahora))
                .param("vence", Timestamp.from(vence))
                .update();
        return new Emitido(token, vence);
    }

    /** Busca por el token recibido; vacío si el formato no es el esperado (sin tocar la base) o no existe. */
    public Optional<Fila> buscar(String token) {
        if (token == null || !FORMATO.matcher(token).matches()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT id, usuario_id, tipo, email, vence, usado FROM token_correo WHERE hash = :hash
                """)
                .param("hash", huella(token))
                .query((rs, n) -> new Fila(rs.getLong("id"), rs.getLong("usuario_id"), rs.getString("tipo"),
                        rs.getString("email"), rs.getTimestamp("vence").toInstant(),
                        rs.getTimestamp("usado") == null ? null : rs.getTimestamp("usado").toInstant()))
                .optional();
    }

    /** Consume el token de forma atómica: verdadero solo para quien lo marca primero. */
    public boolean consumir(long id) {
        return jdbc.sql("UPDATE token_correo SET usado = :ahora WHERE id = :id AND usado IS NULL")
                .param("ahora", Timestamp.from(reloj.instant()))
                .param("id", id)
                .update() == 1;
    }

    /** Invalida los tokens pendientes del usuario; {@code tipo} nulo invalida todos los tipos. */
    public void invalidarPendientes(long usuarioId, String tipo) {
        String filtro = tipo == null ? "" : " AND tipo = :tipo";
        JdbcClient.StatementSpec consulta = jdbc.sql(
                "UPDATE token_correo SET usado = :ahora WHERE usuario_id = :usuario AND usado IS NULL" + filtro)
                .param("ahora", Timestamp.from(reloj.instant()))
                .param("usuario", usuarioId);
        if (tipo != null) {
            consulta = consulta.param("tipo", tipo);
        }
        consulta.update();
    }

    /** Borra los tokens vencidos antes del límite; devuelve cuántos. */
    public int purgarVencidosAntes(Instant limite) {
        return jdbc.sql("DELETE FROM token_correo WHERE vence < :limite")
                .param("limite", Timestamp.from(limite))
                .update();
    }

    static byte[] huella(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible.", e);
        }
    }
}
