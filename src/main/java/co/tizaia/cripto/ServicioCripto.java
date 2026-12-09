package co.tizaia.cripto;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Cifrado simétrico AES-256-GCM. El IV (12 bytes) lo genera siempre este servicio con su
 * único {@link SecureRandom}; quien llama nunca lo elige. Cualquier fallo se reporta como
 * {@link ErrorCripto} sin detalles.
 *
 * <p>Limitación conocida: {@link SecretKeySpec} y {@link Cipher} copian internamente la llave
 * y la JCA no permite borrar esas copias; solo se borran los arreglos que maneja este código.
 */
public class ServicioCripto {

    private static final String TRANSFORMACION = "AES/GCM/NoPadding";
    private static final int BITS_ETIQUETA = 128;
    private static final int LONGITUD_CLAVE = 32;

    private final SecureRandom azar = new SecureRandom();

    /** Crea una DEK nueva de 32 bytes aleatorios. */
    public LlaveAbierta nuevaDek() {
        byte[] dek = new byte[LlaveAbierta.LONGITUD];
        try {
            azar.nextBytes(dek);
            return new LlaveAbierta(dek);
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
    }

    /** Crea un código de recuperación nuevo. */
    public CodigoRecuperacion nuevoCodigo() {
        return CodigoRecuperacion.generar(azar);
    }

    public Cifrado cifrar(LlaveAbierta llave, byte[] texto, byte[] aad) {
        Objects.requireNonNull(llave, "llave");
        Objects.requireNonNull(texto, "texto");
        Objects.requireNonNull(aad, "aad");
        return llave.usar(clave -> cifrarConClave(clave, texto, aad));
    }

    public byte[] descifrar(LlaveAbierta llave, Cifrado cifrado, byte[] aad) {
        Objects.requireNonNull(llave, "llave");
        Objects.requireNonNull(cifrado, "cifrado");
        Objects.requireNonNull(aad, "aad");
        return llave.usar(clave -> descifrarConClave(clave, cifrado, aad));
    }

    /** Cifra un texto; la codificación UTF-8 es estricta (rechaza sustitutos sueltos). */
    public Cifrado cifrarTexto(LlaveAbierta llave, String texto, byte[] aad) {
        Objects.requireNonNull(texto, "texto");
        byte[] plano = aBytes(texto);
        try {
            return cifrar(llave, plano, aad);
        } finally {
            Arrays.fill(plano, (byte) 0);
        }
    }

    /** Descifra a texto; la decodificación UTF-8 es estricta (rechaza bytes inválidos). */
    public String descifrarTexto(LlaveAbierta llave, Cifrado cifrado, byte[] aad) {
        byte[] plano = descifrar(llave, cifrado, aad);
        try {
            return aTexto(plano);
        } finally {
            Arrays.fill(plano, (byte) 0);
        }
    }

    // --- Uso interno del paquete (también para envolver la DEK con una KEK) ---

    /** Cifra con una clave cruda de 32 bytes y un IV nuevo. */
    Cifrado cifrarConClave(byte[] clave, byte[] texto, byte[] aad) {
        byte[] iv = new byte[Cifrado.LONGITUD_IV];
        azar.nextBytes(iv);
        return cifrarConIv(clave, iv, texto, aad);
    }

    /** Solo para el servicio y las pruebas con vectores conocidos: el IV nunca viene de fuera del paquete. */
    Cifrado cifrarConIv(byte[] clave, byte[] iv, byte[] texto, byte[] aad) {
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMACION);
            cipher.init(Cipher.ENCRYPT_MODE, claveAes(clave), new GCMParameterSpec(BITS_ETIQUETA, iv));
            cipher.updateAAD(aad);
            return new Cifrado(iv, cipher.doFinal(texto));
        } catch (GeneralSecurityException e) {
            throw new ErrorCripto();
        }
    }

    byte[] descifrarConClave(byte[] clave, Cifrado cifrado, byte[] aad) {
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMACION);
            cipher.init(Cipher.DECRYPT_MODE, claveAes(clave),
                    new GCMParameterSpec(BITS_ETIQUETA, cifrado.iv()));
            cipher.updateAAD(aad);
            return cipher.doFinal(cifrado.datos());
        } catch (GeneralSecurityException e) {
            throw new ErrorCripto();
        }
    }

    SecureRandom azar() {
        return azar;
    }

    private static SecretKeySpec claveAes(byte[] clave) {
        if (clave == null || clave.length != LONGITUD_CLAVE) {
            throw new ErrorCripto();
        }
        return new SecretKeySpec(clave, "AES");
    }

    private static byte[] aBytes(String texto) {
        try {
            ByteBuffer buffer = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(texto));
            byte[] salida = new byte[buffer.remaining()];
            buffer.get(salida);
            Arrays.fill(buffer.array(), (byte) 0);
            return salida;
        } catch (CharacterCodingException e) {
            throw new ErrorCripto();
        }
    }

    private static String aTexto(byte[] bytes) {
        try {
            CharBuffer buffer = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            String texto = buffer.toString();
            Arrays.fill(buffer.array(), '\0');
            return texto;
        } catch (CharacterCodingException e) {
            throw new ErrorCripto();
        }
    }
}
