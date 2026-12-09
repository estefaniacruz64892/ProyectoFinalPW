package co.tizaia.cripto;

import java.util.Arrays;

/**
 * DEK envuelta (cifrada) con una KEK derivada de contraseña o de código. Es lo que se
 * guarda en {@code llave_usuario}. {@code iteraciones} es 0 cuando la KEK viene de un código.
 */
public record SobreLlave(byte[] salt, byte[] iv, byte[] dekCifrada, int iteraciones) {

    public static final int LONGITUD_SALT = 16;
    public static final int LONGITUD_DEK_CIFRADA = LlaveAbierta.LONGITUD + Cifrado.LONGITUD_ETIQUETA;

    public SobreLlave {
        if (salt == null || salt.length != LONGITUD_SALT
                || iv == null || iv.length != Cifrado.LONGITUD_IV
                || dekCifrada == null || dekCifrada.length != LONGITUD_DEK_CIFRADA
                || iteraciones < 0) {
            throw new IllegalArgumentException("Sobre de llave inválido.");
        }
        salt = salt.clone();
        iv = iv.clone();
        dekCifrada = dekCifrada.clone();
    }

    @Override
    public byte[] salt() {
        return salt.clone();
    }

    @Override
    public byte[] iv() {
        return iv.clone();
    }

    @Override
    public byte[] dekCifrada() {
        return dekCifrada.clone();
    }

    @Override
    public boolean equals(Object otro) {
        return otro instanceof SobreLlave s && iteraciones == s.iteraciones
                && Arrays.equals(salt, s.salt) && Arrays.equals(iv, s.iv)
                && Arrays.equals(dekCifrada, s.dekCifrada);
    }

    @Override
    public int hashCode() {
        int h = Arrays.hashCode(salt);
        h = 31 * h + Arrays.hashCode(iv);
        h = 31 * h + Arrays.hashCode(dekCifrada);
        return 31 * h + iteraciones;
    }

    @Override
    public String toString() {
        return "SobreLlave[protegido]";
    }
}
