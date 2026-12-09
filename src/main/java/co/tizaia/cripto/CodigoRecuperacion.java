package co.tizaia.cripto;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

/**
 * Código de recuperación: 160 bits aleatorios mostrados en Base32 Crockford, 32 caracteres
 * en 8 grupos de 4 separados por guion. Al leerlo se ignoran espacios y guiones, se acepta
 * minúscula y se corrige O a 0, I a 1 y L a 1. La letra U no existe en el alfabeto.
 *
 * <p>La forma canónica (32 caracteres en mayúscula, sin guiones, en ASCII/UTF-8) es la que
 * usa {@link ServicioLlaves} para derivar la KEK. Solo se guardan los 20 bytes; se borran al cerrar.
 */
public final class CodigoRecuperacion implements AutoCloseable {

    static final int BYTES = 20;
    static final int CARACTERES = 32;
    static final int TOPE_ENTRADA = 100;
    private static final char[] ALFABETO = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();

    private final byte[] bytes;
    private boolean abierto = true;

    private CodigoRecuperacion(byte[] bytes) {
        this.bytes = bytes;
    }

    /** Genera un código nuevo con el generador aleatorio recibido. */
    static CodigoRecuperacion generar(SecureRandom azar) {
        byte[] b = new byte[BYTES];
        azar.nextBytes(b);
        return new CodigoRecuperacion(b);
    }

    /** Interpreta lo que escribió el usuario; vacío si no es un código válido. */
    public static Optional<CodigoRecuperacion> leer(String entrada) {
        if (entrada == null || entrada.length() > TOPE_ENTRADA) {
            return Optional.empty();
        }
        byte[] b = new byte[BYTES];
        int cantidad = 0;
        int acumulador = 0;
        int bitsAcumulados = 0;
        int posicion = 0;
        for (int i = 0; i < entrada.length(); i++) {
            char c = entrada.charAt(i);
            if (c == '-' || Character.isWhitespace(c)) {
                continue;
            }
            int valor = valorDe(c);
            if (valor < 0 || cantidad >= CARACTERES) {
                Arrays.fill(b, (byte) 0);
                return Optional.empty();
            }
            cantidad++;
            acumulador = (acumulador << 5) | valor;
            bitsAcumulados += 5;
            if (bitsAcumulados >= 8) {
                bitsAcumulados -= 8;
                b[posicion++] = (byte) (acumulador >> bitsAcumulados);
                acumulador &= (1 << bitsAcumulados) - 1;
            }
        }
        if (cantidad != CARACTERES) {
            Arrays.fill(b, (byte) 0);
            return Optional.empty();
        }
        return Optional.of(new CodigoRecuperacion(b));
    }

    private static int valorDe(char c) {
        char m = (c >= 'a' && c <= 'z') ? (char) (c - 'a' + 'A') : c;
        if (m == 'O') {
            m = '0';
        } else if (m == 'I' || m == 'L') {
            m = '1';
        }
        for (int i = 0; i < ALFABETO.length; i++) {
            if (ALFABETO[i] == m) {
                return i;
            }
        }
        return -1;
    }

    /** Código para mostrar al usuario: 8 grupos de 4 separados por guion. */
    public synchronized String texto() {
        char[] canonico = canonico();
        try {
            StringBuilder sb = new StringBuilder(CARACTERES + 7);
            for (int i = 0; i < canonico.length; i++) {
                if (i > 0 && i % 4 == 0) {
                    sb.append('-');
                }
                sb.append(canonico[i]);
            }
            return sb.toString();
        } finally {
            Arrays.fill(canonico, '\0');
        }
    }

    /** Forma canónica en UTF-8 (ASCII); arreglo nuevo que quien llama debe poner en cero. */
    synchronized byte[] canonicoUtf8() {
        char[] canonico = canonico();
        try {
            byte[] salida = new byte[CARACTERES];
            for (int i = 0; i < CARACTERES; i++) {
                salida[i] = (byte) canonico[i];
            }
            return salida;
        } finally {
            Arrays.fill(canonico, '\0');
        }
    }

    private char[] canonico() {
        if (!abierto) {
            throw new ErrorCripto();
        }
        char[] salida = new char[CARACTERES];
        int acumulador = 0;
        int bitsAcumulados = 0;
        int posicion = 0;
        for (byte b : bytes) {
            acumulador = (acumulador << 8) | (b & 0xFF);
            bitsAcumulados += 8;
            while (bitsAcumulados >= 5) {
                bitsAcumulados -= 5;
                salida[posicion++] = ALFABETO[(acumulador >> bitsAcumulados) & 0x1F];
            }
            acumulador &= (1 << bitsAcumulados) - 1;
        }
        return salida;
    }

    @Override
    public synchronized void close() {
        Arrays.fill(bytes, (byte) 0);
        abierto = false;
    }

    @Override
    public String toString() {
        return "CodigoRecuperacion[protegido]";
    }
}
