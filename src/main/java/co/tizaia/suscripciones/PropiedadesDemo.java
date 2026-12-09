package co.tizaia.suscripciones;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code tiza.demo.*}: ajustes del perfil {@code demo}.
 *
 * @param clave secreto que exige el endpoint de demostración (mínimo 16 caracteres); no se imprime
 */
@ConfigurationProperties("tiza.demo")
public record PropiedadesDemo(String clave) {

    /** Largo mínimo aceptado para la clave de demostración. */
    public static final int LARGO_MINIMO = 16;

    /** Verdadero si hay clave y alcanza el largo mínimo. */
    public boolean claveValida() {
        return clave != null && clave.length() >= LARGO_MINIMO;
    }

    @Override
    public String toString() {
        return "PropiedadesDemo[clave=***]";
    }
}
