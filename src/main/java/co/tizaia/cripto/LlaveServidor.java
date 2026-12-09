package co.tizaia.cripto;

import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Function;

/**
 * Llave del servidor (32 bytes) que protege el sobre de respaldo de la DEK de cada cuenta. Vive en
 * la configuración (variable {@code TIZA_LLAVE_RESPALDO}), fuera de la base de datos: quien tenga la
 * base y esta llave puede abrir los respaldos. Guarda una copia propia del material; nunca aparece en
 * {@code toString}. Se mantiene durante toda la vida de la aplicación.
 */
public final class LlaveServidor {

    public static final int LONGITUD = 32;

    static final String AYUDA = "Defina TIZA_LLAVE_RESPALDO: 32 bytes en Base64. Genérela con: "
            + "$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); "
            + "[Convert]::ToBase64String($b)";

    private final byte[] material;

    /** Copia el material recibido; quien llama conserva su arreglo y debe borrarlo por su cuenta. */
    public LlaveServidor(byte[] material) {
        if (material == null || material.length != LONGITUD) {
            throw new IllegalArgumentException(AYUDA);
        }
        this.material = material.clone();
    }

    /**
     * Lee la llave desde su texto Base64.
     *
     * @throws IllegalStateException con instrucciones claras si falta o no decodifica a 32 bytes
     */
    public static LlaveServidor desdeBase64(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(AYUDA);
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("TIZA_LLAVE_RESPALDO no es Base64 válido. " + AYUDA);
        }
        try {
            if (bytes.length != LONGITUD) {
                throw new IllegalStateException("TIZA_LLAVE_RESPALDO debe decodificar a exactamente "
                        + LONGITUD + " bytes. " + AYUDA);
            }
            return new LlaveServidor(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Ejecuta la función con el material de la llave. El arreglo es el interno: la función no debe
     * conservarlo, devolverlo ni modificarlo.
     */
    public <T> T usar(Function<byte[], T> funcion) {
        Objects.requireNonNull(funcion, "funcion");
        return funcion.apply(material);
    }

    @Override
    public String toString() {
        return "LlaveServidor[protegida]";
    }
}
