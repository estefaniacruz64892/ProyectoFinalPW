package co.tizaia.consultas;

import co.tizaia.config.ErrorNegocio;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Cuerpos JSON de entrada de {@code /api/casos} y {@code /api/mensajes} (campos desconocidos como
 * {@code usar_rag} se ignoran) y su validación. Los {@code toString} no muestran el contenido.
 */
public final class Entradas {

    public static final int MAX_TEXTO = 8000;
    public static final int MAX_TITULO = 120;
    public static final int MAX_TITULO_INICIAL = 80;

    static final String MENSAJE_GENERAL = "Revisa los datos enviados.";
    static final String TEXTO_VACIO = "Escribe tu consulta.";
    static final String TEXTO_LARGO = "La consulta no puede superar 8000 caracteres.";
    static final String TITULO_VACIO = "Escribe un título.";
    static final String TITULO_LARGO = "El título no puede superar 120 caracteres.";
    static final String CARACTERES = "Contiene caracteres no permitidos.";
    static final String VALOR = "La valoración debe ser -1, 0 o 1.";

    private static final Pattern ESPACIOS = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern SALTO = Pattern.compile("\\R");

    private Entradas() {
    }

    public record Texto(String texto) {
        @Override
        public String toString() {
            return "Texto[***]";
        }
    }

    public record Titulo(String titulo) {
        @Override
        public String toString() {
            return "Titulo[***]";
        }
    }

    public record Valoracion(Integer valor) {
    }

    // ------------------------------------------------------------ validación

    /** Texto recortado de 1 a 8000 caracteres, sin NUL ni sustitutos sueltos. */
    public static String texto(Texto cuerpo) {
        String bruto = cuerpo == null || cuerpo.texto() == null ? "" : cuerpo.texto();
        String texto = bruto.strip();
        if (texto.isEmpty()) {
            throw invalido("texto", TEXTO_VACIO);
        }
        if (texto.length() > MAX_TEXTO) {
            throw invalido("texto", TEXTO_LARGO);
        }
        if (!esTextoSeguro(texto)) {
            throw invalido("texto", CARACTERES);
        }
        return texto;
    }

    /** Título con los espacios colapsados, de 1 a 120 caracteres, sin NUL ni sustitutos sueltos. */
    public static String titulo(Titulo cuerpo) {
        String bruto = cuerpo == null || cuerpo.titulo() == null ? "" : cuerpo.titulo();
        if (!esTextoSeguro(bruto)) {
            throw invalido("titulo", CARACTERES);
        }
        String titulo = ESPACIOS.matcher(bruto).replaceAll(" ").strip();
        if (titulo.isEmpty()) {
            throw invalido("titulo", TITULO_VACIO);
        }
        if (titulo.length() > MAX_TITULO) {
            throw invalido("titulo", TITULO_LARGO);
        }
        return titulo;
    }

    /** {@code -1}, {@code 0} o {@code 1}; ausente u otro valor es 400. */
    public static int valor(Valoracion cuerpo) {
        Integer valor = cuerpo == null ? null : cuerpo.valor();
        if (valor == null || valor < -1 || valor > 1) {
            throw invalido("valor", VALOR);
        }
        return valor;
    }

    /**
     * Título inicial de un caso: primera línea no vacía del texto, con espacios colapsados y de
     * hasta 80 caracteres sin partir un par sustituto.
     */
    public static String tituloInicial(String texto) {
        String linea = "";
        for (String candidata : SALTO.split(texto)) {
            String limpia = ESPACIOS.matcher(candidata).replaceAll(" ").strip();
            if (!limpia.isEmpty()) {
                linea = limpia;
                break;
            }
        }
        if (linea.isEmpty()) {
            return "Consulta";
        }
        if (linea.length() <= MAX_TITULO_INICIAL) {
            return linea;
        }
        int fin = MAX_TITULO_INICIAL;
        if (Character.isHighSurrogate(linea.charAt(fin - 1)) && Character.isLowSurrogate(linea.charAt(fin))) {
            fin--;
        }
        return linea.substring(0, fin).stripTrailing();
    }

    /** Sin NUL y con todos los sustitutos bien formados (si no, UTF-8 estricto los rechazaría). */
    static boolean esTextoSeguro(String texto) {
        for (int i = 0; i < texto.length(); i++) {
            char c = texto.charAt(i);
            if (c == '\0') {
                return false;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= texto.length() || !Character.isLowSurrogate(texto.charAt(i + 1))) {
                    return false;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private static ErrorNegocio invalido(String campo, String mensaje) {
        return new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_GENERAL, Map.of(campo, mensaje));
    }
}
