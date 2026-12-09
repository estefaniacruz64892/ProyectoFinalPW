package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import co.tizaia.config.ErrorNegocio;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Validación de las entradas de consultas y título inicial (sin Spring). */
class EntradasTest {

    private static Map<String, String> campos(Runnable accion) {
        ErrorNegocio e = catchThrowableOfType(ErrorNegocio.class, accion::run);
        assertThat(e).isNotNull();
        assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        return e.campos();
    }

    @Test
    void textoSeRecortaYAceptaDeUnoAOchoMil() {
        assertThat(Entradas.texto(new Entradas.Texto("  hola \n"))).isEqualTo("hola");
        assertThat(Entradas.texto(new Entradas.Texto("x".repeat(8000)))).hasSize(8000);
        assertThat(campos(() -> Entradas.texto(new Entradas.Texto("x".repeat(8001))))).containsOnlyKeys("texto");
        assertThat(campos(() -> Entradas.texto(new Entradas.Texto(" \n\t ")))).containsOnlyKeys("texto");
        assertThat(campos(() -> Entradas.texto(new Entradas.Texto(null)))).containsOnlyKeys("texto");
        assertThat(campos(() -> Entradas.texto(null))).containsOnlyKeys("texto");
    }

    @Test
    void rechazaNulYSustitutosSueltos() {
        assertThat(campos(() -> Entradas.texto(new Entradas.Texto("ho\0la")))).containsOnlyKeys("texto");
        assertThat(campos(() -> Entradas.texto(new Entradas.Texto("hola " + (char) 0xD800)))).containsOnlyKeys("texto");
        assertThat(campos(() -> Entradas.texto(new Entradas.Texto((char) 0xDC00 + " hola")))).containsOnlyKeys("texto");
        assertThat(campos(() -> Entradas.titulo(new Entradas.Titulo("ti\0tulo")))).containsOnlyKeys("titulo");
        assertThat(campos(() -> Entradas.titulo(new Entradas.Titulo("t" + (char) 0xD83D)))).containsOnlyKeys("titulo");
        // Un par bien formado sí vale.
        assertThat(Entradas.texto(new Entradas.Texto("hola 😀"))).isEqualTo("hola 😀");
    }

    @Test
    void tituloColapsaEspaciosYLimitaA120() {
        assertThat(Entradas.titulo(new Entradas.Titulo("  Mi \t  título\n  largo "))).isEqualTo("Mi título largo");
        assertThat(Entradas.titulo(new Entradas.Titulo("a".repeat(120)))).hasSize(120);
        assertThat(Entradas.titulo(new Entradas.Titulo("a" + " ".repeat(300) + "b"))).isEqualTo("a b");
        assertThat(campos(() -> Entradas.titulo(new Entradas.Titulo("a".repeat(121))))).containsOnlyKeys("titulo");
        assertThat(campos(() -> Entradas.titulo(new Entradas.Titulo("  \n ")))).containsOnlyKeys("titulo");
        assertThat(campos(() -> Entradas.titulo(null))).containsOnlyKeys("titulo");
    }

    @Test
    void valorSoloAceptaMenosUnoCeroYUno() {
        assertThat(Entradas.valor(new Entradas.Valoracion(-1))).isEqualTo(-1);
        assertThat(Entradas.valor(new Entradas.Valoracion(0))).isZero();
        assertThat(Entradas.valor(new Entradas.Valoracion(1))).isEqualTo(1);
        assertThat(campos(() -> Entradas.valor(new Entradas.Valoracion(2)))).containsOnlyKeys("valor");
        assertThat(campos(() -> Entradas.valor(new Entradas.Valoracion(-2)))).containsOnlyKeys("valor");
        assertThat(campos(() -> Entradas.valor(new Entradas.Valoracion(null)))).containsOnlyKeys("valor");
        assertThat(campos(() -> Entradas.valor(null))).containsOnlyKeys("valor");
    }

    @Test
    void tituloInicialEsLaPrimeraLineaNoVaciaDe80Caracteres() {
        assertThat(Entradas.tituloInicial("\n  \n  Primera línea  \nsegunda")).isEqualTo("Primera línea");
        assertThat(Entradas.tituloInicial("a   b")).isEqualTo("a b");
        assertThat(Entradas.tituloInicial("x".repeat(200))).hasSize(80);
        assertThat(Entradas.tituloInicial("x".repeat(80))).hasSize(80);
        assertThat(Entradas.tituloInicial("uno\rdos")).isEqualTo("uno");
        assertThat(Entradas.tituloInicial("uno" + (char) 0x2028 + "dos")).isEqualTo("uno");
    }

    @Test
    void tituloInicialNoPartePares() {
        // 79 letras y un emoji: el par ocuparía las posiciones 79 y 80, así que se corta antes.
        String texto = "a".repeat(79) + "😀" + "fin";
        String titulo = Entradas.tituloInicial(texto);
        assertThat(titulo).isEqualTo("a".repeat(79));
        // 78 letras y un emoji caben completos (80 unidades).
        String cabe = Entradas.tituloInicial("a".repeat(78) + "😀" + "fin");
        assertThat(cabe).hasSize(80).endsWith("😀");
        assertThat(Entradas.esTextoSeguro(titulo)).isTrue();
        assertThat(Entradas.esTextoSeguro(cabe)).isTrue();
    }
}
