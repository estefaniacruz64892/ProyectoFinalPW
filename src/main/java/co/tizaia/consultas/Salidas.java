package co.tizaia.consultas;

import java.time.Instant;
import java.util.List;

/** Cuerpos JSON de salida de las consultas (snake_case por la configuración de Jackson). */
public final class Salidas {

    private Salidas() {
    }

    public record CasoResumen(long id, String titulo, Instant creado, Instant actualizado) {
        @Override
        public String toString() {
            return "CasoResumen[id=" + id + "]";
        }
    }

    public record ListaCasos(List<CasoResumen> casos) {
    }

    /** {@code valoracion} es {@code null}, {@code 1} o {@code -1}; {@code fuentes} va vacío en esta entrega. */
    public record MensajeVista(long id, String autor, String texto, Instant creado, Integer valoracion,
                               List<Object> fuentes) {
        @Override
        public String toString() {
            return "MensajeVista[id=" + id + ", autor=" + autor + "]";
        }
    }

    /** {@code adjuntos} y {@code documentos} van vacíos en esta entrega. */
    public record CasoDetalle(long id, String titulo, Instant creado, Instant actualizado,
                              List<MensajeVista> mensajes, List<Object> adjuntos, List<Object> documentos) {
        @Override
        public String toString() {
            return "CasoDetalle[id=" + id + "]";
        }
    }

    public record CasoCreado(long casoId, MensajeVista respuesta) {
        @Override
        public String toString() {
            return "CasoCreado[casoId=" + casoId + "]";
        }
    }

    public record ConRespuesta(MensajeVista respuesta) {
        @Override
        public String toString() {
            return "ConRespuesta[***]";
        }
    }

    public record ConTitulo(String titulo) {
        @Override
        public String toString() {
            return "ConTitulo[***]";
        }
    }

    public record Ok(boolean ok) {
    }

    /** {@code valoracion} es {@code null} cuando se quita la valoración. */
    public record ConValoracion(Integer valoracion) {
    }
}
