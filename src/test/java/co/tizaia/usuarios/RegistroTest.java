package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioCripto;
import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.PruebaAcceso;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** POST /api/auth/registro: cuenta, llaves, codigo, sesion y validaciones. */
class RegistroTest extends PruebaAcceso {

    private static final String CODIGO = "^([0-9A-HJKMNP-TV-Z]{4}-){7}[0-9A-HJKMNP-TV-Z]{4}$";

    @Autowired
    private ServicioLlaves llaves;

    @Autowired
    private ServicioCripto cripto;

    @Autowired
    private RepositorioLlaves repositorioLlaves;

    @Test
    void registroCompletoCreaCuentaLlavesCodigoYSesion() throws Exception {
        ClientePrueba c = cliente();
        String email = ClientePrueba.emailUnico();
        MvcResult r = c.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(email, ClientePrueba.CLAVE));

        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        JsonNode cuerpo = ClientePrueba.json(r);
        assertThat(cuerpo.get("siguiente").asString()).isEqualTo("/planes");
        // 160 bits: 32 caracteres Base32 en 8 grupos de 4.
        String codigo = cuerpo.get("codigo_recuperacion").asString();
        assertThat(codigo).matches(CODIGO);
        assertThat(codigo.replace("-", "")).hasSize(32);

        Map<String, Object> fila = jdbc.queryForMap("SELECT * FROM usuario WHERE email = ?", email);
        assertThat(fila.get("nombre")).isEqualTo("Ana Pérez");
        assertThat(fila.get("rol")).isEqualTo("usuario");
        assertThat(fila.get("estado")).isEqualTo("activo");
        assertThat(fila.get("version_seguridad")).isEqualTo(0);
        assertThat((String) fila.get("password_hash")).startsWith("$2").isNotEqualTo(ClientePrueba.CLAVE);
        long id = ((Number) fila.get("id")).longValue();

        // Dos sobres: contrasena y codigo (la DEK jamas en claro).
        LlaveUsuario llave = repositorioLlaves.findById(id).orElseThrow();
        assertThat(llave.sobreCodigo()).isPresent();
        try (LlaveAbierta conPassword = llaves.abrirConPassword(llave.sobrePassword(),
                ClientePrueba.CLAVE.toCharArray(), id)) {
            byte[] aad = "contenido".getBytes();
            var cifrado = cripto.cifrar(conPassword, "hola".getBytes(), aad);
            // El sobre del codigo abre la MISMA DEK.
            var leido = co.tizaia.cripto.CodigoRecuperacion.leer(codigo).orElseThrow();
            try (LlaveAbierta conCodigo = llaves.abrirConCodigo(llave.sobreCodigo().orElseThrow(), leido, id)) {
                assertThat(cripto.descifrar(conCodigo, cifrado, aad)).isEqualTo("hola".getBytes());
            } finally {
                leido.close();
            }
        }

        // Queda autenticado: /api/auth/yo responde con su cuenta, y el evento se registro tras el commit.
        MvcResult yo = c.get("/api/auth/yo");
        assertThat(yo.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(yo).get("email").asString()).isEqualTo(email);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'registro' AND usuario_id = ? AND ip = ?",
                Integer.class, id, c.ip())).isEqualTo(1);
    }

    @Test
    void correoRepetidoConOtrasMayusculasEs409ConCamposEmail() throws Exception {
        ClientePrueba c = cliente();
        String email = ClientePrueba.emailUnico();
        c.registrar(email, ClientePrueba.CLAVE);

        ClientePrueba otro = cliente();
        MvcResult r = otro.post("/api/auth/registro",
                ClientePrueba.cuerpoRegistro("  " + email.toUpperCase() + " ", ClientePrueba.CLAVE));

        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(ClientePrueba.json(r).get("campos").get("email").asString()).isEqualTo("Este correo ya está registrado.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE email = ?", Integer.class, email)).isEqualTo(1);
        // No dejo sesion autenticada.
        assertThat(otro.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void registrosSimultaneosDelMismoCorreoSoloCreanUno() throws Exception {
        String email = ClientePrueba.emailUnico();
        List<ClientePrueba> clientes = List.of(cliente(), cliente(), cliente(), cliente());
        for (ClientePrueba c : clientes) {
            c.csrf();
        }
        var pool = java.util.concurrent.Executors.newFixedThreadPool(clientes.size());
        var salida = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<Integer>> futuros = clientes.stream().map(c -> pool.submit(() -> {
            salida.await();
            return c.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(email, ClientePrueba.CLAVE))
                    .getResponse().getStatus();
        })).toList();
        salida.countDown();
        int creados = 0;
        int conflictos = 0;
        for (var f : futuros) {
            int estado = f.get();
            if (estado == 201) {
                creados++;
            } else if (estado == 409) {
                conflictos++;
            }
        }
        pool.shutdownNow();
        assertThat(creados).isEqualTo(1);
        assertThat(conflictos).isEqualTo(clientes.size() - 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE email = ?", Integer.class, email)).isEqualTo(1);
    }

    @Test
    void normalizaLosDatosAntesDeGuardar() throws Exception {
        ClientePrueba c = cliente();
        String email = ClientePrueba.emailUnico();
        Map<String, Object> cuerpo = ClientePrueba.cuerpoRegistro("  " + email.toUpperCase() + "  ", " Clave-Con-Espacios-1 ");
        cuerpo.put("nombre", "  Ana Pérez  ");
        cuerpo.put("password_confirmacion", " Clave-Con-Espacios-1 ");
        assertThat(c.post("/api/auth/registro", cuerpo).getResponse().getStatus()).isEqualTo(201);

        assertThat(jdbc.queryForObject("SELECT nombre FROM usuario WHERE email = ?", String.class, email))
                .isEqualTo("Ana Pérez");
        // La contrasena NO se recorta: con los espacios entra, sin ellos no.
        ClientePrueba otro = cliente();
        assertThat(otro.login(email, "Clave-Con-Espacios-1").getResponse().getStatus()).isEqualTo(401);
        assertThat(otro.login(email, " Clave-Con-Espacios-1 ").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void laValidacionDevuelveCamposConLosMensajesDelFront() throws Exception {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("nombre", "A");
        cuerpo.put("email", "no-es-correo");
        cuerpo.put("institucion", "");
        cuerpo.put("cargo", "x");
        cuerpo.put("password", "corta");
        cuerpo.put("password_confirmacion", "otra");
        cuerpo.put("acepta_terminos", false);

        MvcResult r = cliente().post("/api/auth/registro", cuerpo);

        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        JsonNode campos = ClientePrueba.json(r).get("campos");
        assertThat(campos.get("nombre").asString()).isEqualTo("Escribe tu nombre completo.");
        assertThat(campos.get("email").asString()).isEqualTo("Escribe un correo válido.");
        assertThat(campos.get("institucion").asString()).isEqualTo("Escribe el nombre de la institución educativa.");
        assertThat(campos.get("cargo").asString()).isEqualTo("Indica tu cargo o rol en la institución.");
        assertThat(campos.get("password").asString()).isEqualTo("Usa al menos 10 caracteres.");
        assertThat(campos.get("password_confirmacion").asString()).isEqualTo("Las contraseñas no coinciden.");
        assertThat(campos.get("acepta_terminos").asString())
                .isEqualTo("Debes aceptar los términos y la política de privacidad.");
    }

    @Test
    void camposAusentesYNulosNoRompen() throws Exception {
        MvcResult r = cliente().post("/api/auth/registro", "{}");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("campos").size()).isEqualTo(7);
        MvcResult nulos = cliente().post("/api/auth/registro", "{\"nombre\":null,\"email\":null,\"acepta_terminos\":null}");
        assertThat(nulos.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void jsonMalformadoEs400() throws Exception {
        MvcResult r = cliente().post("/api/auth/registro", "{no es json");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(ClientePrueba.json(r).get("error").asString()).contains("JSON");
    }

    @Test
    void rechazaControlesLargosYContrasenaDeMasDe72Bytes() throws Exception {
        Map<String, Object> cuerpo = ClientePrueba.cuerpoRegistro(ClientePrueba.emailUnico(), ClientePrueba.CLAVE);
        cuerpo.put("nombre", "Ana\u0007Pérez");
        cuerpo.put("cargo", "c".repeat(81));
        String larga = "a1".repeat(37);
        cuerpo.put("password", larga);
        cuerpo.put("password_confirmacion", larga);

        JsonNode campos = ClientePrueba.json(cliente().post("/api/auth/registro", cuerpo)).get("campos");

        assertThat(campos.get("nombre").asString()).isEqualTo("Contiene caracteres no permitidos.");
        assertThat(campos.get("cargo").asString()).contains("80");
        assertThat(campos.get("password").asString()).contains("72");
    }

    @Test
    void elRegistroSeLimitaA20PorIpYHora() throws Exception {
        ClientePrueba c = cliente();
        for (int i = 0; i < 20; i++) {
            // Cada registro cuenta para el limite de la IP.
            assertThat(c.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(ClientePrueba.emailUnico(), ClientePrueba.CLAVE))
                    .getResponse().getStatus()).isEqualTo(201);
        }
        MvcResult r = c.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(ClientePrueba.emailUnico(), ClientePrueba.CLAVE));
        assertThat(r.getResponse().getStatus()).isEqualTo(429);
        assertThat(ClientePrueba.json(r).get("error").asString()).isEqualTo("Demasiados intentos. Intenta de nuevo en unos minutos.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'login.bloqueado' AND ip = ?",
                Integer.class, c.ip())).isEqualTo(1);
        reloj.avanzar(java.time.Duration.ofHours(1));
        assertThat(c.post("/api/auth/registro", ClientePrueba.cuerpoRegistro(ClientePrueba.emailUnico(), ClientePrueba.CLAVE))
                .getResponse().getStatus()).isEqualTo(201);
    }
}
