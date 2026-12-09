package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.tizaia.config.ErrorNegocio;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

/** Validacion y normalizacion de las entradas de acceso (sin Spring). */
class ValidadorTest {

    private static Solicitudes.Registro registro(String nombre, String email, String institucion, String cargo,
            String password, String confirmacion, Boolean terminos) {
        return new Solicitudes.Registro(nombre, email, institucion, cargo, password, confirmacion, terminos, null, null);
    }

    private static Solicitudes.Registro valido() {
        return registro("Ana Pérez", "ana@colegio.edu.co", "Colegio San José", "Rectora", "Clave-Prueba-2026",
                "Clave-Prueba-2026", true);
    }

    private static Map<String, String> campos(Runnable accion) {
        ErrorNegocio e = (ErrorNegocio) catchThrowable(accion);
        assertThat(e).isNotNull();
        assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        return e.campos();
    }

    private static Throwable catchThrowable(Runnable accion) {
        try {
            accion.run();
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    @Test
    void normalizaRecortaYPasaElCorreoAMinusculas() {
        Solicitudes.Registro r = Validador.registro(registro("  Ana Pérez ", "  ANA@Colegio.EDU.co ",
                " Colegio ", " Rectora ", "Clave-Prueba-2026", "Clave-Prueba-2026", true));
        assertThat(r.nombre()).isEqualTo("Ana Pérez");
        assertThat(r.email()).isEqualTo("ana@colegio.edu.co");
        assertThat(r.institucion()).isEqualTo("Colegio");
        assertThat(r.cargo()).isEqualTo("Rectora");
    }

    @Test
    void laContrasenaNoSeRecorta() {
        Solicitudes.Registro r = Validador.registro(registro("Ana Pérez", "ana@x.co", "Colegio", "Rectora",
                " Clave-Prueba-2026 ", " Clave-Prueba-2026 ", true));
        assertThat(r.password()).isEqualTo(" Clave-Prueba-2026 ");
    }

    @Test
    void todoNuloDaTodosLosErroresConLosNombresDelFront() {
        Map<String, String> c = campos(() -> Validador.registro(registro(null, null, null, null, null, null, null)));
        assertThat(c).containsOnlyKeys("nombre", "email", "institucion", "cargo", "password",
                "password_confirmacion", "acepta_terminos");
        assertThat(c).containsEntry("nombre", "Escribe tu nombre completo.")
                .containsEntry("email", "Escribe un correo válido.")
                .containsEntry("institucion", "Escribe el nombre de la institución educativa.")
                .containsEntry("cargo", "Indica tu cargo o rol en la institución.")
                .containsEntry("password", "Usa al menos 10 caracteres.")
                .containsEntry("password_confirmacion", "Las contraseñas no coinciden.")
                .containsEntry("acepta_terminos", "Debes aceptar los términos y la política de privacidad.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"sin-arroba", "a@b", "a b@c.co", "@c.co", "a@@c.co", "ñandú@colegio.edu.co", "a@c.co\n"})
    void rechazaCorreosInvalidos(String email) {
        // "a@c.co\n" se recorta y es valido: se comprueba aparte.
        if (email.endsWith("\n")) {
            assertThat(Validador.emailNormalizado(email)).contains("a@c.co");
            return;
        }
        assertThat(campos(() -> Validador.login(new Solicitudes.Login(email, "x")))).containsKey("email");
    }

    @Test
    void elCorreoSuperiorA254CaracteresSeRechaza() {
        String largo = "a".repeat(250) + "@c.co";
        assertThat(Validador.emailNormalizado(largo)).isEmpty();
        assertThat(Validador.emailNormalizado("a".repeat(248) + "@c.co")).isPresent();
    }

    @ParameterizedTest
    @CsvSource({
            "corta1A,Usa al menos 10 caracteres.",
            "soloLetrasAbcdef,Combina letras y números.",
            "1234567890123,Combina letras y números.",
            "ñññññññññ1,Combina letras y números."})
    void reglasDeContrasena(String password, String mensaje) {
        assertThat(Validador.errorPassword(password)).isEqualTo(mensaje);
    }

    @Test
    void contrasenaValidaYLimiteDe72Bytes() {
        assertThat(Validador.errorPassword("abcdefghi1")).isNull();
        assertThat(Validador.errorPassword("a1".repeat(36))).isNull(); // 72 bytes exactos
        assertThat(Validador.errorPassword("a1".repeat(36) + "b")).isEqualTo("La contraseña no puede superar 72 bytes.");
        // Con tildes cada caracter ocupa 2 bytes: 36 "é" + digitos = mas de 72 bytes.
        assertThat(Validador.errorPassword("é".repeat(36) + "a1")).isNotNull();
        assertThat(Validador.excedeBytes("x".repeat(100_000))).isTrue();
    }

    @Test
    void rechazaCaracteresDeControlEnNombreInstitucionYCargo() {
        Map<String, String> c = campos(() -> Validador.registro(registro("Ana\u0007Pérez", "ana@x.co",
                "Cole\ngio", "Rec\u0000tora", "Clave-Prueba-2026", "Clave-Prueba-2026", true)));
        assertThat(c).containsOnlyKeys("nombre", "institucion", "cargo");
        assertThat(c.get("nombre")).isEqualTo("Contiene caracteres no permitidos.");
    }

    @Test
    void aceptaEspaciosNormalesYRechazaLosSeparadoresDeLineaUnicode() {
        assertThat(Validador.registro(registro("Ana María Pérez", "a@x.co", "Colegio San José", "Rectora general",
                "Clave-Prueba-2026", "Clave-Prueba-2026", true)).nombre()).isEqualTo("Ana María Pérez");
        String separadorDeLinea = "Ana" + (char) 0x2028 + "Pérez";
        String separadorDeParrafo = "Colegio" + (char) 0x2029 + "Uno";
        Map<String, String> c = campos(() -> Validador.registro(registro(separadorDeLinea, "a@x.co",
                separadorDeParrafo, "Rectora", "Clave-Prueba-2026", "Clave-Prueba-2026", true)));
        assertThat(c).containsOnlyKeys("nombre", "institucion");
        assertThat(c.get("nombre")).isEqualTo("Contiene caracteres no permitidos.");
    }

    @Test
    void respetaLosMaximosDelEsquema() {
        assertThat(Validador.registro(registro("n".repeat(120), "a@x.co", "i".repeat(160), "c".repeat(80),
                "Clave-Prueba-2026", "Clave-Prueba-2026", true))).isNotNull();
        Map<String, String> c = campos(() -> Validador.registro(registro("n".repeat(121), "a@x.co",
                "i".repeat(161), "c".repeat(81), "Clave-Prueba-2026", "Clave-Prueba-2026", true)));
        assertThat(c).containsOnlyKeys("nombre", "institucion", "cargo");
        assertThat(c.get("nombre")).isEqualTo("El nombre no puede superar 120 caracteres.");
    }

    @Test
    void laConfirmacionDebeCoincidirExactamente() {
        Map<String, String> c = campos(() -> Validador.registro(registro("Ana Pérez", "a@x.co", "Colegio",
                "Rectora", "Clave-Prueba-2026", "clave-Prueba-2026", true)));
        assertThat(c).containsOnlyKeys("password_confirmacion");
    }

    @Test
    void elTerminoDebeSerVerdaderoExplicito() {
        assertThat(campos(() -> Validador.registro(registro("Ana Pérez", "a@x.co", "Colegio", "Rectora",
                "Clave-Prueba-2026", "Clave-Prueba-2026", false)))).containsOnlyKeys("acepta_terminos");
        assertThat(Validador.registro(valido()).aceptaTerminos()).isTrue();
    }

    @Test
    void loginSoloValidaLaForma() {
        assertThat(campos(() -> Validador.login(new Solicitudes.Login("a@x.co", null)))).containsOnlyKeys("password")
                .containsEntry("password", "Escribe tu contraseña.");
        // Una contraseña "debil" no es un error de formato en el login.
        assertThat(Validador.login(new Solicitudes.Login("A@X.co", "1")).email()).isEqualTo("a@x.co");
    }

    @Test
    void recuperarValidaFormatoPeroNoElContenidoDelCodigo() {
        Map<String, String> c = campos(() -> Validador.recuperar(new Solicitudes.Recuperar("mal", " ", "corta", "otra")));
        assertThat(c).containsOnlyKeys("email", "codigo", "password", "password_confirmacion");
        assertThat(c.get("codigo")).isEqualTo("Escribe tu código de recuperación.");
        // Un codigo con basura es un fallo de recuperacion, no de formato.
        assertThat(Validador.recuperar(new Solicitudes.Recuperar("a@x.co", "esto-no-es-un-codigo", "Clave-Prueba-2026",
                "Clave-Prueba-2026")).codigo()).isEqualTo("esto-no-es-un-codigo");
    }

    @Test
    void passwordYCodigoUsanLosNombresDelFront() {
        assertThat(campos(() -> Validador.password(new Solicitudes.Password(null, "corta", null))))
                .containsOnlyKeys("actual", "nueva", "confirmacion");
        assertThat(campos(() -> Validador.codigo(new Solicitudes.Codigo(null)))).containsOnlyKeys("actual");
        assertThatThrownBy(() -> Validador.perfil(new Solicitudes.Perfil(null, null, null)))
                .isInstanceOfSatisfying(ErrorNegocio.class,
                        e -> assertThat(e.campos()).containsOnlyKeys("nombre", "institucion", "cargo"));
    }

    @Test
    void losDtoNoExponenSecretosEnToString() {
        assertThat(valido().toString()).doesNotContain("Clave-Prueba", "ana@");
        assertThat(new Solicitudes.Login("a@x.co", "Clave-Prueba-2026").toString()).doesNotContain("Clave");
        assertThat(new Solicitudes.Password("Actual-1234567", "Nueva-1234567", "x").toString()).doesNotContain("1234");
        assertThat(new Respuestas.ConCodigo("/login", "AAAA-BBBB").toString()).doesNotContain("AAAA");
    }
}
