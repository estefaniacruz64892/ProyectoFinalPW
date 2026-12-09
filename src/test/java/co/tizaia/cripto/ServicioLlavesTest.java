package co.tizaia.cripto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class ServicioLlavesTest {

    private static final int ITER_PRUEBA = 1_000;

    private final ServicioCripto cripto = new ServicioCripto();
    private final LlaveServidor servidor = LlavesRapidas.llaveServidorPrueba();
    private final ServicioLlaves llaves = new ServicioLlaves(cripto, servidor, ITER_PRUEBA);

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] material(LlaveAbierta llave) {
        return llave.usar(byte[]::clone);
    }

    @Test
    void envolverYAbrirConPassword() {
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            SobreLlave sobre = llaves.envolverConPassword(dek, "Contrasena123".toCharArray(), 5);
            assertThat(sobre.iteraciones()).isEqualTo(ITER_PRUEBA);
            try (LlaveAbierta abierta = llaves.abrirConPassword(sobre, "Contrasena123".toCharArray(), 5)) {
                assertThat(material(abierta)).isEqualTo(material(dek));
            }
        }
    }

    @Test
    void envolverYAbrirConCodigo() {
        try (LlaveAbierta dek = cripto.nuevaDek(); CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
            SobreLlave sobre = llaves.envolverConCodigo(dek, codigo, 5);
            assertThat(sobre.iteraciones()).isZero();
            // El usuario lo reescribe en minúsculas y con espacios.
            String escrito = codigo.texto().toLowerCase().replace('-', ' ');
            try (CodigoRecuperacion leido = CodigoRecuperacion.leer(escrito).orElseThrow();
                    LlaveAbierta abierta = llaves.abrirConCodigo(sobre, leido, 5)) {
                assertThat(material(abierta)).isEqualTo(material(dek));
            }
        }
    }

    @Test
    void envolverYAbrirConServidor() {
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            Cifrado respaldo = llaves.envolverConServidor(dek, 5);
            assertThat(respaldo.datos()).hasSize(SobreLlave.LONGITUD_DEK_CIFRADA);
            try (LlaveAbierta abierta = llaves.abrirConServidor(respaldo, 5)) {
                assertThat(material(abierta)).isEqualTo(material(dek));
            }
        }
    }

    @Test
    void respaldoDeOtroUsuarioNoSeAbre() {
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            Cifrado respaldo = llaves.envolverConServidor(dek, 5);
            assertThatThrownBy(() -> llaves.abrirConServidor(respaldo, 6)).isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void respaldoNoSeAbreConOtraLlaveDelServidor() {
        byte[] otra = new byte[LlaveServidor.LONGITUD];
        Arrays.fill(otra, (byte) 9);
        ServicioLlaves conOtra = new ServicioLlaves(cripto, new LlaveServidor(otra), ITER_PRUEBA);
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            Cifrado respaldo = llaves.envolverConServidor(dek, 5);
            assertThatThrownBy(() -> conOtra.abrirConServidor(respaldo, 5)).isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void respaldoNoSeConfundeConElSobreDeLaContrasena() {
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            Cifrado respaldo = llaves.envolverConServidor(dek, 5);
            // La AAD distingue la clase de sobre: aunque se usara otra KEK, el contexto no coincide.
            assertThat(Aad.dekRespaldo(5)).isNotEqualTo(Aad.dekPassword(5)).isNotEqualTo(Aad.dekCodigo(5));
            assertThat(respaldo.toString()).doesNotContain(HexFormat.of().formatHex(respaldo.datos()));
        }
    }

    @Test
    void passwordErradaFalla() {
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            SobreLlave sobre = llaves.envolverConPassword(dek, "Contrasena123".toCharArray(), 5);
            assertThatThrownBy(() -> llaves.abrirConPassword(sobre, "Contrasena124".toCharArray(), 5))
                    .isInstanceOf(ErrorCripto.class).hasNoCause();
            assertThatThrownBy(() -> llaves.abrirConPassword(sobre, "contrasena123".toCharArray(), 5))
                    .isInstanceOf(ErrorCripto.class);
            assertThatThrownBy(() -> llaves.abrirConPassword(sobre, new char[0], 5))
                    .isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void codigoErradoFalla() {
        try (LlaveAbierta dek = cripto.nuevaDek();
                CodigoRecuperacion bueno = cripto.nuevoCodigo();
                CodigoRecuperacion otro = cripto.nuevoCodigo()) {
            SobreLlave sobre = llaves.envolverConCodigo(dek, bueno, 5);
            assertThatThrownBy(() -> llaves.abrirConCodigo(sobre, otro, 5)).isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void saltYIvDistintosEnCadaEnvoltura() {
        try (LlaveAbierta dek = cripto.nuevaDek(); CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
            char[] pw = "Contrasena123".toCharArray();
            SobreLlave a = llaves.envolverConPassword(dek, pw, 5);
            SobreLlave c = llaves.envolverConPassword(dek, pw, 5);
            assertThat(a.salt()).hasSize(16).isNotEqualTo(c.salt());
            assertThat(a.iv()).isNotEqualTo(c.iv());
            assertThat(a.dekCifrada()).isNotEqualTo(c.dekCifrada());

            SobreLlave k1 = llaves.envolverConCodigo(dek, codigo, 5);
            SobreLlave k2 = llaves.envolverConCodigo(dek, codigo, 5);
            assertThat(k1.salt()).isNotEqualTo(k2.salt());
        }
    }

    @Test
    void sobreDeOtroUsuarioNoAbre() {
        try (LlaveAbierta dek = cripto.nuevaDek(); CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
            char[] pw = "Contrasena123".toCharArray();
            SobreLlave sobrePw = llaves.envolverConPassword(dek, pw, 5);
            SobreLlave sobreCodigo = llaves.envolverConCodigo(dek, codigo, 5);
            assertThatThrownBy(() -> llaves.abrirConPassword(sobrePw, pw, 6)).isInstanceOf(ErrorCripto.class);
            assertThatThrownBy(() -> llaves.abrirConCodigo(sobreCodigo, codigo, 6)).isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void sobreDePasswordNoSirveComoSobreDeCodigoNiAlReves() {
        try (LlaveAbierta dek = cripto.nuevaDek(); CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
            SobreLlave sobrePw = llaves.envolverConPassword(dek, "Contrasena123".toCharArray(), 5);
            SobreLlave sobreCodigo = llaves.envolverConCodigo(dek, codigo, 5);
            assertThatThrownBy(() -> llaves.abrirConCodigo(sobrePw, codigo, 5)).isInstanceOf(ErrorCripto.class);
            // Un sobre de código presentado como de contraseña trae iteraciones 0: se rechaza.
            assertThatThrownBy(() -> llaves.abrirConPassword(sobreCodigo, "Contrasena123".toCharArray(), 5))
                    .isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void sobreAlteradoFalla() {
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            char[] pw = "Contrasena123".toCharArray();
            SobreLlave s = llaves.envolverConPassword(dek, pw, 5);
            byte[] salt = s.salt();
            salt[0] ^= 1;
            byte[] cifrada = s.dekCifrada();
            cifrada[3] ^= 1;
            assertThatThrownBy(() -> llaves.abrirConPassword(
                    new SobreLlave(salt, s.iv(), s.dekCifrada(), s.iteraciones()), pw, 5))
                    .isInstanceOf(ErrorCripto.class);
            assertThatThrownBy(() -> llaves.abrirConPassword(
                    new SobreLlave(s.salt(), s.iv(), cifrada, s.iteraciones()), pw, 5))
                    .isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void reenvolverConservaLaDekYElContenidoPrevioSigueLegible() {
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            byte[] aad = Aad.mensaje(5, 1, 1, "user");
            Cifrado previo = cripto.cifrar(dek, b("consulta previa"), aad);

            SobreLlave viejo = llaves.envolverConPassword(dek, "ClaveVieja123".toCharArray(), 5);
            try (LlaveAbierta abierta = llaves.abrirConPassword(viejo, "ClaveVieja123".toCharArray(), 5)) {
                SobreLlave nuevo = llaves.envolverConPassword(abierta, "ClaveNueva456".toCharArray(), 5);
                assertThatThrownBy(() -> llaves.abrirConPassword(nuevo, "ClaveVieja123".toCharArray(), 5))
                        .isInstanceOf(ErrorCripto.class);
                try (LlaveAbierta reabierta = llaves.abrirConPassword(nuevo, "ClaveNueva456".toCharArray(), 5)) {
                    assertThat(cripto.descifrar(reabierta, previo, aad)).isEqualTo(b("consulta previa"));
                    assertThat(material(reabierta)).isEqualTo(material(dek));
                }
            }
        }
    }

    @Test
    void envolverConLlaveCerradaLanza() {
        LlaveAbierta dek = cripto.nuevaDek();
        dek.close();
        assertThatThrownBy(() -> llaves.envolverConPassword(dek, "Contrasena123".toCharArray(), 5))
                .isInstanceOf(ErrorCripto.class);
    }

    @Test
    void rechazaIteracionesFueraDeRangoSinDerivar() {
        ServicioLlaves normal = new ServicioLlaves(cripto, servidor); // 600.000
        char[] pw = "Contrasena123".toCharArray();
        for (int iter : new int[] {0, 1, 599_999, 5_000_001, Integer.MAX_VALUE}) {
            SobreLlave s = new SobreLlave(new byte[16], new byte[12], new byte[48], iter);
            assertThatThrownBy(() -> normal.abrirConPassword(s, pw, 5)).isInstanceOf(ErrorCripto.class);
        }
        // El mínimo aceptado sigue el valor configurado.
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            SobreLlave debil = llaves.envolverConPassword(dek, pw, 5); // 1.000
            assertThatThrownBy(() -> normal.abrirConPassword(debil, pw, 5)).isInstanceOf(ErrorCripto.class);
            SobreLlave justo = new SobreLlave(debil.salt(), debil.iv(), debil.dekCifrada(), ITER_PRUEBA - 1);
            assertThatThrownBy(() -> llaves.abrirConPassword(justo, pw, 5)).isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void constructorValidaIteraciones() {
        assertThatThrownBy(() -> new ServicioLlaves(cripto, servidor, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ServicioLlaves(cripto, servidor, 5_000_001)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void configuracionPorDefectoUsa600milIteraciones() {
        ServicioLlaves normal = new ServicioLlaves(cripto, servidor);
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            char[] pw = "Contrasena123".toCharArray();
            SobreLlave sobre = normal.envolverConPassword(dek, pw, 5);
            assertThat(sobre.iteraciones()).isEqualTo(600_000);
            try (LlaveAbierta abierta = normal.abrirConPassword(sobre, pw, 5)) {
                assertThat(material(abierta)).isEqualTo(material(dek));
            }
        }
    }

    @Test
    void passwordNoAsciiSeCodificaEnUtf8() throws GeneralSecurityException {
        char[] pw = "Contraseña-Ñandú-Ángel-ü".toCharArray();
        int iter = 3;
        ServicioLlaves bajo = new ServicioLlaves(cripto, servidor, iter);
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            SobreLlave sobre = bajo.envolverConPassword(dek, pw, 5);

            // Derivación independiente: PBKDF2-HMAC-SHA256 manual con la contraseña en UTF-8.
            byte[] kek = pbkdf2Manual(new String(pw).getBytes(StandardCharsets.UTF_8), sobre.salt(), iter);
            assertThat(bajo.derivarKekPassword(pw, sobre.salt(), iter)).isEqualTo(kek);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(kek, "AES"), new GCMParameterSpec(128, sobre.iv()));
            cipher.updateAAD(Aad.dekPassword(5));
            assertThat(cipher.doFinal(sobre.dekCifrada())).isEqualTo(material(dek));

            // Y una contraseña con otra normalización o sin acentos no abre.
            assertThatThrownBy(() -> bajo.abrirConPassword(sobre, "Contrasena-Nandu-Angel-u".toCharArray(), 5))
                    .isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void kekDeCodigoEsHmacConSaltYFormaCanonica() throws GeneralSecurityException {
        try (CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
            byte[] salt = new byte[16];
            Arrays.fill(salt, (byte) 9);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            mac.update(b("tiza:kek-codigo:v1"));
            mac.update(b(codigo.texto().replace("-", "")));
            assertThat(llaves.derivarKekCodigo(codigo, salt)).isEqualTo(mac.doFinal());
        }
    }

    @Test
    void vectorPbkdf2HmacSha256() {
        // Vectores publicados (RFC 7914 / pruebas de PBKDF2-HMAC-SHA256): P="password", S="salt".
        HexFormat hex = HexFormat.of();
        char[] pw = "password".toCharArray();
        byte[] salt = b("salt");
        assertThat(hex.formatHex(llaves.derivarKekPassword(pw, salt, 1)))
                .isEqualTo("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b");
        assertThat(hex.formatHex(llaves.derivarKekPassword(pw, salt, 2)))
                .isEqualTo("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43");
        assertThat(hex.formatHex(llaves.derivarKekPassword(pw, salt, 4096)))
                .isEqualTo("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a");
        // La implementación manual de la prueba coincide con los mismos vectores.
        assertThat(hex.formatHex(pbkdf2Manual(b("password"), salt, 4096)))
                .isEqualTo("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a");
    }

    /** PBKDF2-HMAC-SHA256 de un solo bloque (32 bytes), escrito aparte para contrastar. */
    private static byte[] pbkdf2Manual(byte[] password, byte[] salt, int iteraciones) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(password, "HmacSHA256"));
            mac.update(salt);
            mac.update(ByteBuffer.allocate(4).putInt(1).array());
            byte[] u = mac.doFinal();
            byte[] t = u.clone();
            for (int i = 1; i < iteraciones; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < t.length; j++) {
                    t[j] ^= u[j];
                }
            }
            return t;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
