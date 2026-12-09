package co.tizaia.usuarios;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Detecta errores de escritura frecuentes en el dominio de un correo (gmial.com, gmail.con, ...) y
 * propone el correo corregido. Misma lógica que {@code sugerirCorreo} en {@code acceso.js}.
 *
 * <p>Reglas: un dominio exacto de un proveedor conocido no genera sugerencia; un final inventado
 * ({@code .con}, {@code .comm}, ...) se corrige a {@code .com}; un final real pero ambiguo
 * ({@code .co}, {@code .cm}, {@code .om}) solo se corrige si el resto coincide con un proveedor
 * conocido; y un dominio de al menos 5 caracteres a distancia Damerau-Levenshtein 2 o menos de uno
 * conocido se sustituye por ese. Los dominios institucionales no generan sugerencia.
 */
public final class SugerenciaCorreo {

    /** Proveedores sobre los que se sugiere. El orden desempata. */
    static final List<String> CONOCIDOS = List.of("gmail.com", "hotmail.com", "hotmail.es", "outlook.com",
            "outlook.es", "live.com", "yahoo.com", "yahoo.es", "icloud.com", "msn.com", "protonmail.com",
            "proton.me");

    /** Dominios legítimos y cercanos a los anteriores: nunca se corrigen. */
    private static final Set<String> EXENTOS = Set.of("me.com", "mac.com", "aol.com", "gmx.com", "mail.com",
            "zoho.com", "pm.me", "hey.com");

    /** Finales que no existen: siempre son un error de escritura de ".com". */
    private static final List<String> FINALES_INVENTADOS = List.of("con", "cmo", "comm", "coom", "vom", "xom",
            "ocm", "co.m");

    /** Finales reales (.co es de Colombia, .cm y .om también existen): solo se corrigen junto a un proveedor. */
    private static final List<String> FINALES_AMBIGUOS = List.of("co", "cm", "om");

    private static final int MIN_LARGO = 5;
    private static final int DISTANCIA_MAXIMA = 2;

    private SugerenciaCorreo() {
    }

    /** Correo sugerido completo, o vacío si no hay nada que corregir. Espera el correo ya normalizado. */
    public static Optional<String> para(String email) {
        if (email == null) {
            return Optional.empty();
        }
        int arroba = email.lastIndexOf('@');
        if (arroba <= 0 || arroba == email.length() - 1) {
            return Optional.empty();
        }
        String local = email.substring(0, arroba);
        String dominio = email.substring(arroba + 1);
        return dominioSugerido(dominio).filter(d -> !d.equals(dominio)).map(d -> local + "@" + d);
    }

    static Optional<String> dominioSugerido(String dominio) {
        if (CONOCIDOS.contains(dominio) || EXENTOS.contains(dominio)) {
            return Optional.empty();
        }
        String corregido = corregirFinal(dominio);
        if (corregido != null) {
            if (CONOCIDOS.contains(corregido)) {
                return Optional.of(corregido);
            }
            Optional<String> cercano = masCercano(corregido);
            if (cercano.isPresent()) {
                return cercano;
            }
            // Un final inventado se corrige aunque el proveedor sea desconocido; uno ambiguo, no.
            return esFinalInventado(dominio) ? Optional.of(corregido) : Optional.empty();
        }
        // Un nombre que ya es el de un proveedor (hotmail.fr, yahoo.com.co) no se toca.
        String nombre = dominio.substring(0, dominio.indexOf('.') < 0 ? dominio.length() : dominio.indexOf('.'));
        boolean nombreConocido = CONOCIDOS.stream().anyMatch(c -> c.startsWith(nombre + "."));
        if (nombreConocido) {
            return Optional.empty();
        }
        return masCercano(dominio);
    }

    /** Cambia un final erróneo por ".com"; {@code null} si el dominio no termina en uno de ellos. */
    private static String corregirFinal(String dominio) {
        for (String f : FINALES_INVENTADOS) {
            if (dominio.endsWith("." + f)) {
                return dominio.substring(0, dominio.length() - f.length()) + "com";
            }
        }
        for (String f : FINALES_AMBIGUOS) {
            if (dominio.endsWith("." + f)) {
                return dominio.substring(0, dominio.length() - f.length()) + "com";
            }
        }
        return null;
    }

    private static boolean esFinalInventado(String dominio) {
        return FINALES_INVENTADOS.stream().anyMatch(f -> dominio.endsWith("." + f));
    }

    private static Optional<String> masCercano(String dominio) {
        if (dominio.length() < MIN_LARGO) {
            return Optional.empty();
        }
        String mejor = null;
        int mejorDistancia = DISTANCIA_MAXIMA + 1;
        for (String conocido : CONOCIDOS) {
            int d = distancia(dominio, conocido);
            if (d < mejorDistancia) {
                mejor = conocido;
                mejorDistancia = d;
            }
        }
        return Optional.ofNullable(mejor);
    }

    /** Distancia Damerau-Levenshtein (variante de cadenas óptimas): inserción, borrado, cambio y transposición. */
    static int distancia(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int costo = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int m = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + costo);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    m = Math.min(m, d[i - 2][j - 2] + 1);
                }
                d[i][j] = m;
            }
        }
        return d[a.length()][b.length()];
    }
}
