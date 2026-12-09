package co.tizaia.vistas;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Plan tal como lo pinta la pagina de planes. */
public record PlanVista(String codigo, String nombre, long precioCop) {

    /** Precio en pesos con punto de miles, por ejemplo {@code $20.000}. */
    public String precioFormateado() {
        DecimalFormatSymbols simbolos = DecimalFormatSymbols.getInstance(Locale.ROOT);
        simbolos.setGroupingSeparator('.');
        return "$" + new DecimalFormat("#,##0", simbolos).format(precioCop);
    }
}
