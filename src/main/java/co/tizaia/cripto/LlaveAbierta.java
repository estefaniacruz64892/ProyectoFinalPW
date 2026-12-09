package co.tizaia.cripto;

import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;

/**
 * Llave de datos (DEK) de 32 bytes en memoria. Se guarda en la sesión HTTP y se borra al
 * cerrarse o al salir de ella. No es {@code Serializable} a propósito.
 *
 * <p>Todo acceso al material de la llave ocurre dentro de {@link #usar(Function)}, que es
 * sincronizado: {@link #close()} espera a que terminen las operaciones en curso y después
 * pone el arreglo en cero. Una llave cerrada lanza {@link ErrorCripto}; jamás se opera con ceros.
 */
public final class LlaveAbierta implements AutoCloseable, HttpSessionBindingListener {

    public static final int LONGITUD = 32;

    private final byte[] dek;
    private boolean abierta = true;

    /** Copia la llave recibida; quien llama conserva su arreglo y debe borrarlo por su cuenta. */
    LlaveAbierta(byte[] dek) {
        if (dek == null || dek.length != LONGITUD) {
            throw new ErrorCripto();
        }
        this.dek = dek.clone();
    }

    /**
     * Ejecuta la función con el material de la llave. El arreglo es el interno: la función no
     * debe conservarlo, devolverlo ni modificarlo, y no debe cerrar esta misma llave.
     *
     * @throws ErrorCripto si la llave está cerrada
     */
    public synchronized <T> T usar(Function<byte[], T> funcion) {
        Objects.requireNonNull(funcion, "funcion");
        if (!abierta) {
            throw new ErrorCripto();
        }
        return funcion.apply(dek);
    }

    public synchronized boolean estaAbierta() {
        return abierta;
    }

    /** Idempotente: espera a las operaciones en curso y borra el arreglo. */
    @Override
    public synchronized void close() {
        Arrays.fill(dek, (byte) 0);
        abierta = false;
    }

    @Override
    public void valueUnbound(HttpSessionBindingEvent evento) {
        close();
    }

    @Override
    public String toString() {
        return "LlaveAbierta[protegida]";
    }
}
