package co.tizaia.suscripciones;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code tiza.vencimiento.*}.
 *
 * @param activo si la tarea programada de vencimiento corre (por defecto sí); las pruebas la apagan
 */
@ConfigurationProperties("tiza.vencimiento")
public record PropiedadesVencimiento(@DefaultValue("true") boolean activo) {
}
