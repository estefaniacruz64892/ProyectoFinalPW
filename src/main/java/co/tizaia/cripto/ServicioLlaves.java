package co.tizaia.cripto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Envuelve y abre la DEK de un usuario con una KEK derivada de su contraseña (PBKDF2) o de su
 * código de recuperación (HMAC-SHA256), y la respalda con la llave del servidor. La envoltura es
 * AES-256-GCM con AAD ligada al usuario.
 *
 * <p>La contraseña se codifica en UTF-8 (lo hace el proveedor SunJCE de PBKDF2). El código se
 * usa en su forma canónica de 32 caracteres sin guiones, en mayúscula, codificada en UTF-8.
 * Las KEK y las DEK temporales se ponen en cero en {@code finally}.
 */
public class ServicioLlaves {

    public static final int ITERACIONES_PASSWORD = 600_000;
    public static final int ITERACIONES_MAXIMAS = 5_000_000;

    private static final int BITS_KEK = 256;
    private static final byte[] ETIQUETA_CODIGO = "tiza:kek-codigo:v1".getBytes(StandardCharsets.UTF_8);

    private final ServicioCripto cripto;
    private final LlaveServidor servidor;
    private final int iteraciones;

    public ServicioLlaves(ServicioCripto cripto, LlaveServidor servidor) {
        this(cripto, servidor, ITERACIONES_PASSWORD);
    }

    /** Solo para pruebas: reduce las iteraciones (que también pasan a ser el mínimo aceptado al abrir). */
    ServicioLlaves(ServicioCripto cripto, LlaveServidor servidor, int iteraciones) {
        this.cripto = Objects.requireNonNull(cripto, "cripto");
        this.servidor = Objects.requireNonNull(servidor, "servidor");
        if (iteraciones < 1 || iteraciones > ITERACIONES_MAXIMAS) {
            throw new IllegalArgumentException("Iteraciones fuera de rango.");
        }
        this.iteraciones = iteraciones;
    }

    public SobreLlave envolverConPassword(LlaveAbierta dek, char[] password, long usuarioId) {
        Objects.requireNonNull(dek, "dek");
        byte[] aad = Aad.dekPassword(usuarioId);
        byte[] salt = salt();
        byte[] kek = derivarKekPassword(password, salt, iteraciones);
        try {
            Cifrado c = dek.usar(llave -> cripto.cifrarConClave(kek, llave, aad));
            return new SobreLlave(salt, c.iv(), c.datos(), iteraciones);
        } finally {
            Arrays.fill(kek, (byte) 0);
        }
    }

    public LlaveAbierta abrirConPassword(SobreLlave sobre, char[] password, long usuarioId) {
        Objects.requireNonNull(sobre, "sobre");
        byte[] aad = Aad.dekPassword(usuarioId);
        if (sobre.iteraciones() < iteraciones || sobre.iteraciones() > ITERACIONES_MAXIMAS) {
            throw new ErrorCripto();
        }
        byte[] kek = derivarKekPassword(password, sobre.salt(), sobre.iteraciones());
        try {
            return abrir(sobre, kek, aad);
        } finally {
            Arrays.fill(kek, (byte) 0);
        }
    }

    public SobreLlave envolverConCodigo(LlaveAbierta dek, CodigoRecuperacion codigo, long usuarioId) {
        Objects.requireNonNull(dek, "dek");
        byte[] aad = Aad.dekCodigo(usuarioId);
        byte[] salt = salt();
        byte[] kek = derivarKekCodigo(codigo, salt);
        try {
            Cifrado c = dek.usar(llave -> cripto.cifrarConClave(kek, llave, aad));
            return new SobreLlave(salt, c.iv(), c.datos(), 0);
        } finally {
            Arrays.fill(kek, (byte) 0);
        }
    }

    public LlaveAbierta abrirConCodigo(SobreLlave sobre, CodigoRecuperacion codigo, long usuarioId) {
        Objects.requireNonNull(sobre, "sobre");
        byte[] aad = Aad.dekCodigo(usuarioId);
        byte[] kek = derivarKekCodigo(codigo, sobre.salt());
        try {
            return abrir(sobre, kek, aad);
        } finally {
            Arrays.fill(kek, (byte) 0);
        }
    }

    /**
     * Respaldo de la DEK con la llave del servidor: AES-256-GCM directamente con esa llave como KEK
     * (ya es aleatoria y de 32 bytes: no necesita derivación) y AAD ligada al usuario. No lleva salt.
     */
    public Cifrado envolverConServidor(LlaveAbierta dek, long usuarioId) {
        Objects.requireNonNull(dek, "dek");
        byte[] aad = Aad.dekRespaldo(usuarioId);
        return servidor.usar(kek -> dek.usar(llave -> cripto.cifrarConClave(kek, llave, aad)));
    }

    public LlaveAbierta abrirConServidor(Cifrado respaldo, long usuarioId) {
        Objects.requireNonNull(respaldo, "respaldo");
        byte[] aad = Aad.dekRespaldo(usuarioId);
        byte[] dek = servidor.usar(kek -> cripto.descifrarConClave(kek, respaldo, aad));
        try {
            return new LlaveAbierta(dek);
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
    }

    private LlaveAbierta abrir(SobreLlave sobre, byte[] kek, byte[] aad) {
        byte[] dek = cripto.descifrarConClave(kek, new Cifrado(sobre.iv(), sobre.dekCifrada()), aad);
        try {
            return new LlaveAbierta(dek);
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
    }

    private byte[] salt() {
        byte[] salt = new byte[SobreLlave.LONGITUD_SALT];
        cripto.azar().nextBytes(salt);
        return salt;
    }

    /** PBKDF2WithHmacSHA256 de 256 bits. Quien llama pone el resultado en cero. */
    byte[] derivarKekPassword(char[] password, byte[] salt, int iteraciones) {
        if (password == null || password.length == 0) {
            throw new ErrorCripto();
        }
        PBEKeySpec spec = new PBEKeySpec(password, salt, iteraciones, BITS_KEK);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new ErrorCripto();
        } finally {
            spec.clearPassword();
        }
    }

    /** HMAC-SHA256(clave = salt, mensaje = etiqueta || código canónico). Quien llama pone el resultado en cero. */
    byte[] derivarKekCodigo(CodigoRecuperacion codigo, byte[] salt) {
        Objects.requireNonNull(codigo, "codigo");
        byte[] canonico = codigo.canonicoUtf8();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            mac.update(ETIQUETA_CODIGO);
            mac.update(canonico);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new ErrorCripto();
        } finally {
            Arrays.fill(canonico, (byte) 0);
        }
    }
}
