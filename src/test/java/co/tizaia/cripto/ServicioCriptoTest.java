package co.tizaia.cripto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ServicioCriptoTest {

    private final ServicioCripto cripto = new ServicioCripto();

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void idaYVueltaDeBytesYTexto() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            byte[] aad = Aad.titulo(1, 2);
            Cifrado c = cripto.cifrar(llave, b("hola"), aad);
            assertThat(cripto.descifrar(llave, c, aad)).isEqualTo(b("hola"));

            String texto = "Resolución rectoral: ñandú, 你好, 😀";
            Cifrado t = cripto.cifrarTexto(llave, texto, aad);
            assertThat(cripto.descifrarTexto(llave, t, aad)).isEqualTo(texto);
        }
    }

    @Test
    void textoVacioSeCifraYSeDescifra() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            byte[] aad = Aad.titulo(1, 2);
            Cifrado c = cripto.cifrarTexto(llave, "", aad);
            assertThat(c.datos()).hasSize(Cifrado.LONGITUD_ETIQUETA);
            assertThat(cripto.descifrarTexto(llave, c, aad)).isEmpty();
        }
    }

    @Test
    void ivDistintoYDe12BytesEnCadaCifrado() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            byte[] aad = Aad.titulo(1, 2);
            Set<String> ivs = new HashSet<>();
            Set<String> datos = new HashSet<>();
            for (int i = 0; i < 200; i++) {
                Cifrado c = cripto.cifrar(llave, b("igual"), aad);
                assertThat(c.iv()).hasSize(12);
                ivs.add(HexFormat.of().formatHex(c.iv()));
                datos.add(HexFormat.of().formatHex(c.datos()));
            }
            assertThat(ivs).hasSize(200);
            assertThat(datos).hasSize(200);
        }
    }

    @Test
    void aadAlteradaEnCadaComponenteFalla() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            Cifrado c = cripto.cifrar(llave, b("secreto"), Aad.mensaje(1, 2, 3, "user"));
            assertThat(cripto.descifrar(llave, c, Aad.mensaje(1, 2, 3, "user"))).isEqualTo(b("secreto"));
            assertDescifradoFalla(llave, c, Aad.mensaje(9, 2, 3, "user"));   // usuario
            assertDescifradoFalla(llave, c, Aad.mensaje(1, 9, 3, "user"));   // caso
            assertDescifradoFalla(llave, c, Aad.mensaje(1, 2, 9, "user"));   // registro
            assertDescifradoFalla(llave, c, Aad.mensaje(1, 2, 3, "model"));  // tipo (autor)
        }
    }

    @Test
    void tituloYMensajeNoSeIntercambian() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            Cifrado titulo = cripto.cifrar(llave, b("t"), Aad.titulo(1, 2));
            assertDescifradoFalla(llave, titulo, Aad.mensaje(1, 2, 2, "user"));
            assertDescifradoFalla(llave, titulo, Aad.mensaje(1, 2, 2, "model"));
            Cifrado mensaje = cripto.cifrar(llave, b("m"), Aad.mensaje(1, 2, 2, "user"));
            assertDescifradoFalla(llave, mensaje, Aad.titulo(1, 2));
        }
    }

    @Test
    void llaveAjenaNoDescifra() {
        try (LlaveAbierta a = cripto.nuevaDek(); LlaveAbierta otra = cripto.nuevaDek()) {
            byte[] aad = Aad.titulo(1, 2);
            Cifrado c = cripto.cifrar(a, b("x"), aad);
            assertDescifradoFalla(otra, c, aad);
        }
    }

    @Test
    void textoTagEIvAlteradosFallan() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            byte[] aad = Aad.titulo(1, 2);
            Cifrado c = cripto.cifrar(llave, b("contenido largo de prueba"), aad);

            byte[] datos = c.datos();
            datos[0] ^= 1;                                   // texto cifrado
            assertDescifradoFalla(llave, new Cifrado(c.iv(), datos), aad);

            datos = c.datos();
            datos[datos.length - 1] ^= 1;                    // etiqueta
            assertDescifradoFalla(llave, new Cifrado(c.iv(), datos), aad);

            byte[] iv = c.iv();
            iv[0] ^= 1;                                      // IV
            assertDescifradoFalla(llave, new Cifrado(iv, c.datos()), aad);
        }
    }

    @Test
    void textoNoUtf8SeRechazaEnAmbosSentidos() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            byte[] aad = Aad.titulo(1, 2);
            assertThatThrownBy(() -> cripto.cifrarTexto(llave, "mal\uD800", aad))
                    .isInstanceOf(ErrorCripto.class);
            Cifrado c = cripto.cifrar(llave, new byte[] {(byte) 0xC3, 0x28}, aad);
            assertThatThrownBy(() -> cripto.descifrarTexto(llave, c, aad)).isInstanceOf(ErrorCripto.class);
        }
    }

    @Test
    void llaveCerradaLanzaEnCifrarYDescifrar() {
        LlaveAbierta llave = cripto.nuevaDek();
        byte[] aad = Aad.titulo(1, 2);
        Cifrado c = cripto.cifrar(llave, b("x"), aad);
        llave.close();
        llave.close(); // idempotente
        assertThat(llave.estaAbierta()).isFalse();
        assertThatThrownBy(() -> cripto.cifrar(llave, b("x"), aad)).isInstanceOf(ErrorCripto.class);
        assertThatThrownBy(() -> cripto.descifrar(llave, c, aad)).isInstanceOf(ErrorCripto.class);
        assertThatThrownBy(() -> llave.usar(k -> k)).isInstanceOf(ErrorCripto.class);
    }

    @Test
    void cierreConcurrenteNuncaCifraConLlaveEnCeros() throws Exception {
        byte[] original = new byte[LlaveAbierta.LONGITUD];
        new java.security.SecureRandom().nextBytes(original);
        LlaveAbierta llave = new LlaveAbierta(original);
        byte[] aad = Aad.titulo(1, 2);
        int hilos = 8;
        AtomicInteger exitos = new AtomicInteger();
        CountDownLatch salida = new CountDownLatch(hilos);
        CountDownLatch primerExito = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(hilos + 1);
        try {
            List<Future<List<Cifrado>>> trabajos = new ArrayList<>();
            for (int h = 0; h < hilos; h++) {
                Callable<List<Cifrado>> tarea = () -> {
                    List<Cifrado> hechos = new ArrayList<>();
                    salida.countDown();
                    salida.await();
                    for (int i = 0; i < 20_000; i++) {
                        try {
                            hechos.add(cripto.cifrar(llave, b("mensaje"), aad));
                            exitos.incrementAndGet();
                            primerExito.countDown();
                        } catch (ErrorCripto e) {
                            break; // llave cerrada: lo único permitido es este error
                        }
                    }
                    return hechos;
                };
                trabajos.add(pool.submit(tarea));
            }
            Future<?> cierre = pool.submit(() -> {
                try {
                    primerExito.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                llave.close();
            });
            cierre.get(60, TimeUnit.SECONDS);

            try (LlaveAbierta verificadora = new LlaveAbierta(original)) {
                int total = 0;
                for (Future<List<Cifrado>> trabajo : trabajos) {
                    for (Cifrado c : trabajo.get(60, TimeUnit.SECONDS)) {
                        assertThat(cripto.descifrar(verificadora, c, aad)).isEqualTo(b("mensaje"));
                        total++;
                    }
                }
                assertThat(total).isEqualTo(exitos.get()).isPositive();
            }
        } finally {
            pool.shutdownNow();
            Arrays.fill(original, (byte) 0);
        }
        assertThat(llave.estaAbierta()).isFalse();
    }

    @Test
    void llaveAbiertaNoEsSerializableYValidaLongitud() {
        assertThat(Serializable.class.isAssignableFrom(LlaveAbierta.class)).isFalse();
        assertThatThrownBy(() -> new LlaveAbierta(new byte[31])).isInstanceOf(ErrorCripto.class);
        assertThatThrownBy(() -> new LlaveAbierta(null)).isInstanceOf(ErrorCripto.class);
    }

    @Test
    void constructorCopiaLaLlaveYValueUnboundLaCierra() {
        byte[] origen = new byte[32];
        Arrays.fill(origen, (byte) 7);
        LlaveAbierta llave = new LlaveAbierta(origen);
        Arrays.fill(origen, (byte) 0);
        byte primero = llave.usar(k -> k[0]);
        assertThat(primero).isEqualTo((byte) 7);
        llave.valueUnbound(null);
        assertThat(llave.estaAbierta()).isFalse();
    }

    @Test
    void cifradoYSobreCopiaDefensivaYValidan() {
        byte[] iv = new byte[12];
        byte[] datos = new byte[16];
        Cifrado c = new Cifrado(iv, datos);
        iv[0] = 1;
        datos[0] = 1;
        assertThat(c.iv()[0]).isZero();
        assertThat(c.datos()[0]).isZero();
        c.iv()[1] = 5;
        assertThat(c.iv()[1]).isZero();
        assertThatThrownBy(() -> new Cifrado(new byte[11], new byte[16])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cifrado(new byte[12], new byte[15])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cifrado(null, new byte[16])).isInstanceOf(IllegalArgumentException.class);

        SobreLlave s = new SobreLlave(new byte[16], new byte[12], new byte[48], 0);
        s.salt()[0] = 1;
        assertThat(s.salt()[0]).isZero();
        assertThatThrownBy(() -> new SobreLlave(new byte[15], new byte[12], new byte[48], 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toStringNoRevelaSecretos() {
        try (LlaveAbierta llave = cripto.nuevaDek()) {
            Cifrado c = cripto.cifrar(llave, b("TEXTO-SECRETO"), Aad.titulo(1, 2));
            String hexIv = HexFormat.of().formatHex(c.iv());
            String hexDatos = HexFormat.of().formatHex(c.datos());
            String hexDek = llave.usar(k -> HexFormat.of().formatHex(k));
            SobreLlave sobre = new ServicioLlaves(cripto, LlavesRapidas.llaveServidorPrueba(), 10).envolverConPassword(llave, "clave".toCharArray(), 1);
            try (CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
                String salida = c + "|" + llave + "|" + sobre + "|" + codigo;
                assertThat(salida).doesNotContain(hexIv, hexDatos, hexDek, codigo.texto(), "SECRETO");
                assertThat(salida).doesNotContain(HexFormat.of().formatHex(sobre.dekCifrada()));
            }
        }
    }

    @Test
    void aadTieneElFormatoExactoDelContrato() {
        assertThat(str(Aad.titulo(7, 9))).isEqualTo("tiza|v1|usuario=7|caso=9|registro=9|tipo=titulo");
        assertThat(str(Aad.mensaje(7, 9, 11, "user")))
                .isEqualTo("tiza|v1|usuario=7|caso=9|registro=11|tipo=mensaje.user");
        assertThat(str(Aad.mensaje(7, 9, 11, "model")))
                .isEqualTo("tiza|v1|usuario=7|caso=9|registro=11|tipo=mensaje.model");
        assertThat(str(Aad.dekPassword(7))).isEqualTo("tiza|v1|dek|usuario=7|password");
        assertThat(str(Aad.dekCodigo(7))).isEqualTo("tiza|v1|dek|usuario=7|codigo");
    }

    @Test
    void aadRechazaIdsNoPositivosYAutorInvalido() {
        assertThatThrownBy(() -> Aad.titulo(0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Aad.titulo(1, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Aad.mensaje(1, 1, 0, "user")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Aad.mensaje(1, 1, 1, "admin")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Aad.mensaje(1, 1, 1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Aad.dekPassword(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Aad.dekCodigo(-5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void vectorAesGcm256DeMcGrewViega() {
        // Caso de prueba 16 de "The Galois/Counter Mode of Operation (GCM)": AES-256 con AAD.
        HexFormat hex = HexFormat.of();
        byte[] clave = hex.parseHex("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308");
        byte[] iv = hex.parseHex("cafebabefacedbaddecaf888");
        byte[] plano = hex.parseHex("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a72"
                + "1c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39");
        byte[] aad = hex.parseHex("feedfacedeadbeeffeedfacedeadbeefabaddad2");
        String cifrado = "522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa"
                + "8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662";
        String etiqueta = "76fc6ece0f4e1768cddf8853bb2d551b";

        Cifrado c = cripto.cifrarConIv(clave, iv, plano, aad);
        assertThat(hex.formatHex(c.datos())).isEqualTo(cifrado + etiqueta);

        try (LlaveAbierta llave = new LlaveAbierta(clave)) {
            assertThat(cripto.descifrar(llave, new Cifrado(iv, hex.parseHex(cifrado + etiqueta)), aad))
                    .isEqualTo(plano);
        }
    }

    private void assertDescifradoFalla(LlaveAbierta llave, Cifrado c, byte[] aad) {
        assertThatThrownBy(() -> cripto.descifrar(llave, c, aad))
                .isInstanceOf(ErrorCripto.class)
                .hasNoCause();
    }

    private static String str(byte[] bytes) {
        return new String(bytes, StandardCharsets.US_ASCII);
    }
}
