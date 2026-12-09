package co.tizaia.consultas;

import java.util.Objects;

/**
 * Un mensaje previo del caso que se entrega al motor como contexto. {@code autor} es
 * {@code user} o {@code model}. Su {@code toString} no incluye el contenido.
 */
public record Turno(String autor, String texto) {

    public Turno {
        Objects.requireNonNull(autor, "autor");
        Objects.requireNonNull(texto, "texto");
    }

    public boolean esDelUsuario() {
        return "user".equals(autor);
    }

    @Override
    public String toString() {
        return "Turno[autor=" + autor + ", texto=***]";
    }
}
