package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.Aad;
import co.tizaia.cripto.Cifrado;
import co.tizaia.cripto.CodigoRecuperacion;
import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioCripto;
import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/** POST /api/auth/recuperar. */
class RecuperacionTest extends PruebaAcceso {

    private static final String NUEVA = "Nueva-Clave-2027";
    private static final String GENERICO = "El correo o el código no son válidos.";
    private static final String TEXTO = "contenido previo y confidencial";
    private static final String CODIGO_RE = "^([0-9A-HJKMNP-TV-Z]{4}-){7}[0-9A-HJKMNP-TV-Z]{4}$";

    @Autowired
    private ServicioCripto cripto;

    @Autowired
    private ServicioLlaves llaves;

    @Autowired
    private RepositorioLlaves repositorioLlaves;

    private long idDe(String email) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
    }

    private static Map<String, Object> cuerpo(String email, String codigo, String password, String confirmacion) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("email", email);
        m.put("codigo", codigo);
        m.put("password", password);
        m.put("password_confirmacion", confirmacion);
        return m;
    }

    private MvcResult recuperar(ClientePrueba nav, String email, String codigo) throws Exception {
        return nav.post("/api/auth/recuperar", cuerpo(email, codigo, NUEVA, NUEVA));
    }

    private Cifrado cifrarCon(ClientePrueba nav, long id) {
        LlaveAbierta llave = (LlaveAbierta) nav.sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);
        return cripto.cifrarTexto(llave, TEXTO, Aad.mensaje(id, 1L, 1L, Aad.AUTOR_USUARIO));
    }

    private String descifrarConPassword(long id, String password, Cifrado cifrado) {
        LlaveUsuario fila = repositorioLlaves.findById(id).orElseThrow();
        try (LlaveAbierta dek = llaves.abrirConPassword(fila.sobrePassword(), password.toCharArray(), id)) {
            return cripto.descifrarTexto(dek, cifrado, Aad.mensaje(id, 1L, 1L, Aad.AUTOR_USUARIO));
        }
    }

    private String descifrarConCodigo(long id, String codigo, Cifrado cifrado) {
        LlaveUsuario fila = repositorioLlaves.findById(id).orElseThrow();
        try (CodigoRecuperacion leido = CodigoRecuperacion.leer(codigo).orElseThrow();
             LlaveAbierta dek = llaves.abrirConCodigo(fila.sobreCodigo().orElseThrow(), leido, id)) {
            return cripto.descifrarTexto(dek, cifrado, Aad.mensaje(id, 1L, 1L, Aad.AUTOR_USUARIO));
        }
    }

    @Test
    void recuperarRestableceLaContrasenaConservaLaDekYCierraTodasLasSesiones() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idDe(cuenta.email());
        ClientePrueba a = cliente();
        a.login(cuenta.email(), cuenta.password());
        ClientePrueba b = cliente();
        b.login(cuenta.email(), cuenta.password());
        Cifrado previo = cifrarCon(a, id);
        LlaveAbierta llaveA = (LlaveAbierta) a.sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);
        String hashAntes = jdbc.queryForObject("SELECT password_hash FROM usuario WHERE id = ?", String.class, id);

        ClientePrueba anonimo = cliente();
        MvcResult r = recuperar(anonimo, cuenta.email().toUpperCase(), cuenta.codigo().toLowerCase().replace("-", " "));

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        var json = ClientePrueba.json(r);
        assertThat(json.get("siguiente").asString()).isEqualTo("/login");
        String codigoNuevo = json.get("codigo_recuperacion").asString();
        assertThat(codigoNuevo).matches(CODIGO_RE).isNotEqualTo(cuenta.codigo());
        // NO inicia sesion.
        assertThat(anonimo.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        // Todas las sesiones del usuario cerradas, con la llave borrada.
        assertThat(llaveA.estaAbierta()).isFalse();
        assertThat(a.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        assertThat(b.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
        // Hash y version.
        assertThat(jdbc.queryForObject("SELECT password_hash FROM usuario WHERE id = ?", String.class, id))
                .isNotEqualTo(hashAntes);
        assertThat(jdbc.queryForObject("SELECT version_seguridad FROM usuario WHERE id = ?", Integer.class, id))
                .isEqualTo(1);
        // Contrasena vieja fuera, nueva dentro.
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(401);
        assertThat(cliente().login(cuenta.email(), NUEVA).getResponse().getStatus()).isEqualTo(200);
        // La MISMA DEK: el contenido previo se lee con la contrasena nueva y con el codigo nuevo.
        assertThat(descifrarConPassword(id, NUEVA, previo)).isEqualTo(TEXTO);
        assertThat(descifrarConCodigo(id, codigoNuevo, previo)).isEqualTo(TEXTO);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'recuperacion.ok' AND usuario_id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    @Test
    void elCodigoViejoQuedaInservibleConElMismoErrorGenerico() throws Exception {
        Cuenta cuenta = cliente().registrar();
        assertThat(recuperar(cliente(), cuenta.email(), cuenta.codigo()).getResponse().getStatus()).isEqualTo(200);

        MvcResult segundo = recuperar(cliente(), cuenta.email(), cuenta.codigo());

        assertThat(segundo.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(segundo).get("error").asString()).isEqualTo(GENERICO);
    }

    @Test
    void todosLosFallosSonElMismoErrorSinPistas() throws Exception {
        Cuenta valida = cliente().registrar();
        Cuenta suspendida = cliente().registrar();
        jdbc.update("UPDATE usuario SET estado = 'suspendido' WHERE email = ?", suspendida.email());
        Cuenta sinCodigo = cliente().registrar();
        jdbc.update("UPDATE llave_usuario SET salt_codigo = NULL, iv_codigo = NULL, dek_codigo = NULL WHERE usuario_id = ?",
                idDe(sinCodigo.email()));
        Cuenta ajena = cliente().registrar();

        List<MvcResult> fallos = List.of(
                recuperar(cliente(), ClientePrueba.emailUnico(), valida.codigo()),          // correo inexistente
                recuperar(cliente(), suspendida.email(), suspendida.codigo()),               // suspendida con codigo bueno
                recuperar(cliente(), sinCodigo.email(), valida.codigo()),                    // sin codigo
                recuperar(cliente(), valida.email(), ajena.codigo()),                        // codigo de otra cuenta
                recuperar(cliente(), valida.email(), "0000-0000-0000-0000-0000-0000-0000-0000"), // codigo errado
                recuperar(cliente(), valida.email(), "esto no es un codigo"),                // formato de codigo malo
                recuperar(cliente(), valida.email(), "A".repeat(500)));                      // demasiado largo

        for (MvcResult r : fallos) {
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            assertThat(ClientePrueba.texto(r)).isEqualTo(ClientePrueba.texto(fallos.get(0)));
            assertThat(ClientePrueba.json(r).get("error").asString()).isEqualTo(GENERICO);
            assertThat(ClientePrueba.json(r).has("campos")).isFalse();
        }
        // La cuenta valida no cambio y el codigo sigue sirviendo.
        assertThat(cliente().login(valida.email(), valida.password()).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'recuperacion.fallida'", Integer.class))
                .isGreaterThanOrEqualTo(7);
    }

    @Test
    void elFormatoSeValidaPrimeroYNoCuentaComoIntento() throws Exception {
        Cuenta cuenta = cliente().registrar();
        ClientePrueba nav = cliente();
        for (int i = 0; i < 10; i++) {
            MvcResult r = nav.post("/api/auth/recuperar", cuerpo("mal", "", "corta", "otra"));
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            var campos = ClientePrueba.json(r).get("campos");
            assertThat(campos.get("email").asString()).isEqualTo("Escribe un correo válido.");
            assertThat(campos.get("codigo").asString()).isEqualTo("Escribe tu código de recuperación.");
            assertThat(campos.get("password").asString()).isEqualTo("Usa al menos 10 caracteres.");
            assertThat(campos.get("password_confirmacion").asString()).isEqualTo("Las contraseñas no coinciden.");
        }
        assertThat(recuperar(nav, cuenta.email(), cuenta.codigo()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void despuesDeCincoFallosElSextoIntentoEs429() throws Exception {
        Cuenta cuenta = cliente().registrar();
        for (int i = 0; i < 5; i++) {
            assertThat(recuperar(cliente(), cuenta.email(), "0000-0000-0000-0000-0000-0000-0000-0000").getResponse().getStatus())
                    .isEqualTo(400);
        }
        MvcResult r = recuperar(cliente(), cuenta.email(), cuenta.codigo());
        assertThat(r.getResponse().getStatus()).isEqualTo(429);
        assertThat(ClientePrueba.json(r).get("error").asString())
                .isEqualTo("Demasiados intentos. Intenta de nuevo en unos minutos.");
        // Su contador es propio: el login de la misma cuenta no esta bloqueado.
        assertThat(cliente().login(cuenta.email(), cuenta.password()).getResponse().getStatus()).isEqualTo(200);
        reloj.avanzar(Duration.ofMinutes(15));
        assertThat(recuperar(cliente(), cuenta.email(), cuenta.codigo()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void dosRecuperacionesSimultaneasConElMismoCodigoSoloGanaUna() throws Exception {
        Cuenta cuenta = cliente().registrar();
        long id = idDe(cuenta.email());
        int cantidad = 4;
        List<ClientePrueba> navegadores = new ArrayList<>();
        for (int i = 0; i < cantidad; i++) {
            ClientePrueba nav = cliente();
            nav.csrf();
            navegadores.add(nav);
        }
        ExecutorService pool = Executors.newFixedThreadPool(cantidad);
        CountDownLatch salida = new CountDownLatch(1);
        List<Future<MvcResult>> futuros = new ArrayList<>();
        for (int i = 0; i < cantidad; i++) {
            ClientePrueba nav = navegadores.get(i);
            String clave = "Clave-Ganadora-" + i + "x";
            futuros.add(pool.submit(() -> {
                salida.await();
                return nav.post("/api/auth/recuperar", cuerpo(cuenta.email(), cuenta.codigo(), clave, clave));
            }));
        }
        salida.countDown();
        int exitos = 0;
        int fallos = 0;
        for (Future<MvcResult> f : futuros) {
            int estado = f.get().getResponse().getStatus();
            if (estado == 200) {
                exitos++;
            } else if (estado == 400) {
                fallos++;
            }
        }
        pool.shutdownNow();

        assertThat(exitos).isEqualTo(1);
        assertThat(fallos).isEqualTo(cantidad - 1);
        assertThat(jdbc.queryForObject("SELECT version_seguridad FROM usuario WHERE id = ?", Integer.class, id))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'recuperacion.ok' AND usuario_id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    @Test
    void laRecuperacionNoDejaPasarContrasenasInvalidasNiCodigoEnLaRespuestaDeError() throws Exception {
        Cuenta cuenta = cliente().registrar();
        MvcResult r = cliente().post("/api/auth/recuperar", cuerpo(cuenta.email(), cuenta.codigo(), "a1".repeat(37), "a1".repeat(37)));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").get("password").asString()).contains("72");
        assertThat(ClientePrueba.texto(r)).doesNotContain(cuenta.codigo());
        // El codigo no se gasto.
        assertThat(recuperar(cliente(), cuenta.email(), cuenta.codigo()).getResponse().getStatus()).isEqualTo(200);
    }
}
