package co.tizaia.cripto;

import java.util.Arrays;

/**
 * Resultado de cifrar: IV de 12 bytes y datos (texto cifrado más etiqueta GCM de 16 bytes).
 * Guarda y entrega copias, de modo que ni quien lo crea ni quien lo lee pueden alterarlo.
 */
public record Cifrado(byte[] iv, byte[] datos) {

    public static final int LONGITUD_IV = 12;
    public static final int LONGITUD_ETIQUETA = 16;

    public Cifrado {
        if (iv == null || iv.length != LONGITUD_IV) {
            throw new IllegalArgumentException("El IV debe tener " + LONGITUD_IV + " bytes.");
        }
        if (datos == null || datos.length < LONGITUD_ETIQUETA) {
            throw new IllegalArgumentException("Los datos cifrados deben tener al menos "
                    + LONGITUD_ETIQUETA + " bytes.");
        }
        iv = iv.clone();
        datos = datos.clone();
    }

    @Override
    public byte[] iv() {
        return iv.clone();
    }

    @Override
    public byte[] datos() {
        return datos.clone();
    }

    @Override
    public boolean equals(Object otro) {
        return otro instanceof Cifrado c && Arrays.equals(iv, c.iv) && Arrays.equals(datos, c.datos);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(iv) + Arrays.hashCode(datos);
    }

    @Override
    public String toString() {
        return "Cifrado[protegido]";
    }
}
