package co.tizaia.cripto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** La llave de respaldo del servidor: si falta o es invalida, la aplicacion no debe arrancar. */
class LlaveServidorTest {

    @Test
    void aceptaBase64DeTreintaYDosBytes() {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) 3);
        LlaveServidor llave = LlaveServidor.desdeBase64(Base64.getEncoder().encodeToString(bytes));
        assertThat(llave.usar(byte[]::clone)).isEqualTo(bytes);
    }

    @Test
    void faltanteOVaciaFallaConInstrucciones() {
        for (String valor : new String[] {null, "", "   "}) {
            assertThatThrownBy(() -> LlaveServidor.desdeBase64(valor))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("TIZA_LLAVE_RESPALDO")
                    .hasMessageContaining("RandomNumberGenerator");
        }
    }

    @Test
    void largoIncorrectoOBase64InvalidoFalla() {
        String corta = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> LlaveServidor.desdeBase64(corta)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> LlaveServidor.desdeBase64("esto no es base64!!")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Base64");
    }

    @Test
    void toStringNoRevelaLaLlave() {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) 5);
        String base64 = Base64.getEncoder().encodeToString(bytes);
        assertThat(LlaveServidor.desdeBase64(base64).toString()).doesNotContain(base64);
    }
}
