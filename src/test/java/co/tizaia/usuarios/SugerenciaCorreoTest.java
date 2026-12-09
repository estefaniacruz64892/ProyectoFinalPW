package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SugerenciaCorreoTest {

    @ParameterizedTest
    @CsvSource({
            "ana@gmial.com,ana@gmail.com",
            "ana@hotmial.com,ana@hotmail.com",
            "ana@gmail.con,ana@gmail.com",
            "ana@gmail.co,ana@gmail.com",
            "ana@outlok.es,ana@outlook.es",
            "ana@gmial.con,ana@gmail.com",
            "ana@yahoo.cm,ana@yahoo.com",
            "ana@colegio.con,ana@colegio.com",
            "ana@gmail.co.m,ana@gmail.com"})
    void sugiereElCorreoCorregido(String escrito, String esperado) {
        assertThat(SugerenciaCorreo.para(escrito)).contains(esperado);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ana@gmail.com", "ana@colegio.edu.co", "ana@empresa.co", "ana@mintic.gov.co", "ana@hotmail.fr",
            "ana@yahoo.com.mx", "ana@me.com", "ana@sena.edu.co", "ana@outlook.es", "ana@proton.me"})
    void noSugiereNadaEnDominiosValidosOInstitucionales(String correo) {
        assertThat(SugerenciaCorreo.para(correo)).isEqualTo(Optional.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "sin-arroba", "@gmail.com", "ana@"})
    void entradasSinFormatoNoDanSugerencia(String correo) {
        assertThat(SugerenciaCorreo.para(correo)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"gmail,gmial,1", "abc,abc,0", "abc,acb,1", "abc,xyz,3"})
    void distanciaDamerauLevenshtein(String a, String b, int esperada) {
        assertThat(SugerenciaCorreo.distancia(a, b)).isEqualTo(esperada);
    }
}
