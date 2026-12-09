package co.tizaia.cripto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class CodigoRecuperacionTest {

    private static final Pattern FORMATO =
            Pattern.compile("^[0-9A-HJKMNP-TV-Z]{4}(-[0-9A-HJKMNP-TV-Z]{4}){7}$");

    private final ServicioCripto cripto = new ServicioCripto();

    @Test
    void formatoDeOchoGruposDeCuatro() {
        Set<String> vistos = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            try (CodigoRecuperacion c = cripto.nuevoCodigo()) {
                assertThat(c.texto()).hasSize(39).matches(FORMATO);
                vistos.add(c.texto());
            }
        }
        assertThat(vistos).hasSize(50);
    }

    @Test
    void leerElTextoGeneradoDevuelveElMismoCodigo() {
        try (CodigoRecuperacion c = cripto.nuevoCodigo()) {
            String texto = c.texto();
            try (CodigoRecuperacion leido = CodigoRecuperacion.leer(texto).orElseThrow()) {
                assertThat(leido.texto()).isEqualTo(texto);
            }
        }
    }

    @Test
    void valorConocidoSeCodificaYSeDecodifica() {
        // 20 bytes 0x00 -> todo ceros; 20 bytes 0xFF -> todo 'Z' (31).
        try (CodigoRecuperacion ceros = CodigoRecuperacion.leer("0".repeat(32)).orElseThrow()) {
            assertThat(ceros.texto()).isEqualTo("0000-0000-0000-0000-0000-0000-0000-0000");
        }
        try (CodigoRecuperacion unos = CodigoRecuperacion.leer("z".repeat(32)).orElseThrow()) {
            assertThat(unos.texto()).isEqualTo("ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZ");
        }
        try (CodigoRecuperacion c = CodigoRecuperacion.leer("0000-0000-0000-0000-0000-0000-0000-0001").orElseThrow()) {
            assertThat(c.texto()).endsWith("0001");
        }
    }

    @Test
    void normalizaMinusculasEspaciosGuionesYConfundibles() {
        String base = "0123-4567-89AB-CDEF-GHJK-MNPQ-RSTV-WXYZ";
        String esperado = CodigoRecuperacion.leer(base).orElseThrow().texto();
        assertThat(esperado).isEqualTo(base);

        assertThat(texto("0123456789abcdefghjkmnpqrstvwxyz")).isEqualTo(esperado);
        assertThat(texto("  0123 4567 89ab cdef\tghjk mnpq rstv wxyz \n")).isEqualTo(esperado);
        assertThat(texto("0123-4567-89AB-CDEF-GHJK-MNPQ-RSTV-WXYZ---")).isEqualTo(esperado);

        String confundibles = "OOoo-IIii-LLll-0011-oOiI-lL01-0o1l-OIL1";
        String sustituido = "0000-1111-1111-0011-0011-1101-0011-0111";
        assertThat(texto(confundibles)).isEqualTo(sustituido);
    }

    @Test
    void rechazaInvalidos() {
        String valido = "0123-4567-89AB-CDEF-GHJK-MNPQ-RSTV-WXYZ";
        assertThat(CodigoRecuperacion.leer(null)).isEmpty();
        assertThat(CodigoRecuperacion.leer("")).isEmpty();
        assertThat(CodigoRecuperacion.leer("   ")).isEmpty();
        assertThat(CodigoRecuperacion.leer(valido.substring(0, valido.length() - 1))).isEmpty(); // 31
        assertThat(CodigoRecuperacion.leer(valido + "0")).isEmpty();                              // 33
        assertThat(CodigoRecuperacion.leer(valido.replace('Z', 'U'))).isEmpty();                  // U
        assertThat(CodigoRecuperacion.leer(valido.replace('Z', 'u'))).isEmpty();
        assertThat(CodigoRecuperacion.leer(valido.replace('Z', '!'))).isEmpty();
        assertThat(CodigoRecuperacion.leer(valido.replace('Z', 'ñ'))).isEmpty();
        assertThat(CodigoRecuperacion.leer("0".repeat(31) + "١")).isEmpty();               // dígito no ASCII
        assertThat(CodigoRecuperacion.leer(valido + " ".repeat(200))).isEmpty();                  // tope de longitud
        assertThat(CodigoRecuperacion.leer("0".repeat(5000))).isEmpty();
    }

    @Test
    void cerrarImpideUsarYNoSeRevelaEnToString() {
        CodigoRecuperacion c = cripto.nuevoCodigo();
        String texto = c.texto();
        assertThat(c.toString()).doesNotContain(texto.replace("-", "")).doesNotContain(texto);
        c.close();
        c.close();
        assertThatThrownBy(c::texto).isInstanceOf(ErrorCripto.class);
        assertThatThrownBy(c::canonicoUtf8).isInstanceOf(ErrorCripto.class);
    }

    @Test
    void canonicoSonLos32CaracteresSinGuionesEnUtf8() {
        try (CodigoRecuperacion c = cripto.nuevoCodigo()) {
            assertThat(new String(c.canonicoUtf8(), java.nio.charset.StandardCharsets.UTF_8))
                    .isEqualTo(c.texto().replace("-", ""));
        }
    }

    private static String texto(String entrada) {
        Optional<CodigoRecuperacion> leido = CodigoRecuperacion.leer(entrada);
        assertThat(leido).isPresent();
        try (CodigoRecuperacion c = leido.get()) {
            return c.texto();
        }
    }
}
