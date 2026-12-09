package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.usuarios.Autenticar;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MvcResult;

/** Cifrado en reposo, datos alterados, llave cerrada en plena petición y continuidad tras cambiar o recuperar la contraseña. */
@ExtendWith(OutputCaptureExtension.class)
class ConsultasCifradoTest extends PruebaConsultas {

    private static final String ERROR_GENERICO =
            "{\"error\":\"Ocurrió un error inesperado. Intenta de nuevo más tarde.\"}";
    private static final String NUEVA = "Nueva-Clave-2027";

    private static boolean contiene(byte[] pajar, byte[] aguja) {
        outer:
        for (int i = 0; i + aguja.length <= pajar.length; i++) {
            for (int j = 0; j < aguja.length; j++) {
                if (pajar[i + j] != aguja[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private void intercambiarMensajes(long a, long b) {
        jdbc.update("UPDATE mensaje x SET iv = y.iv, texto_cifrado = y.texto_cifrado FROM mensaje y "
                + "WHERE (x.id = ? AND y.id = ?) OR (x.id = ? AND y.id = ?)", a, b, b, a);
    }

    private void intercambiarTitulos(long a, long b) {
        jdbc.update("UPDATE caso x SET titulo_iv = y.titulo_iv, titulo_cifrado = y.titulo_cifrado FROM caso y "
                + "WHERE (x.id = ? AND y.id = ?) OR (x.id = ? AND y.id = ?)", a, b, b, a);
    }

    private long primerMensajeDeUsuario(long casoId) {
        return jdbc.queryForObject("SELECT min(id) FROM mensaje WHERE caso_id = ? AND autor = 'user'",
                Long.class, casoId);
    }

    // ------------------------------------------------------------ en reposo

    @Test
    void enReposoNiLaBaseNiElLogContienenElTextoEnClaro(CapturedOutput salida) throws Exception {
        String frase = "FRASE-RESERVADA-" + UUID.randomUUID();
        Persona p = suscrita();
        ClientePrueba nav = p.nav();

        long casoId = crearCaso(p, frase + " detalle de la primera pregunta");
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto("Otra pregunta con " + frase)), 200);
        estado(nav.patch("/api/casos/" + casoId, Map.of("titulo", "Título con " + frase)), 200);
        long idRespuesta = abrir(p, casoId).get("mensajes").get(1).get("id").asLong();
        estado(nav.post("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", 1)), 200);
        estado(nav.post("/api/casos/" + casoId + "/regenerar", Map.of()), 200);
        // Un intento fallido: el mensaje de la excepción del motor lleva la pregunta; no debe llegar al log.
        motor.fallar(true);
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto("Pregunta fallida con " + frase)), 502);
        motor.fallar(false);
        // Un 404 y un 400 con el texto en la petición.
        estado(nav.post("/api/casos/123456789/mensajes", texto(frase)), 404);
        estado(nav.post("/api/casos", texto(frase + "\u0000")), 400);

        // Control: la API sí devuelve el texto al dueño (si no, la prueba no probaría nada).
        String devuelto = ClientePrueba.texto(nav.get("/api/casos/" + casoId));
        assertThat(devuelto).contains(frase);
        assertThat(ClientePrueba.texto(nav.get("/api/casos"))).contains(frase);

        byte[] plano = frase.getBytes(StandardCharsets.UTF_8);
        String hex = HexFormat.of().formatHex(plano);
        String base64 = Base64.getEncoder().encodeToString(plano);

        // Todas las columnas bytea, byte a byte.
        List<Map<String, Object>> columnas = jdbc.queryForList("SELECT table_name, column_name "
                + "FROM information_schema.columns WHERE table_schema = 'public' AND data_type = 'bytea'");
        assertThat(columnas).isNotEmpty();
        int filasRevisadas = 0;
        for (Map<String, Object> columna : columnas) {
            String sql = "SELECT \"" + columna.get("column_name") + "\" FROM \"" + columna.get("table_name") + "\"";
            for (byte[] valor : jdbc.queryForList(sql, byte[].class)) {
                if (valor != null) {
                    filasRevisadas++;
                    assertThat(contiene(valor, plano)).as("%s.%s", columna.get("table_name"),
                            columna.get("column_name")).isFalse();
                }
            }
        }
        assertThat(filasRevisadas).isGreaterThanOrEqualTo(6);

        // Toda la base como texto (los bytea salen en hexadecimal): ni la frase ni su hex ni su base64.
        List<String> tablas = jdbc.queryForList("SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_type = 'BASE TABLE'", String.class);
        assertThat(tablas).contains("caso", "mensaje", "usuario", "evento");
        for (String tabla : tablas) {
            String volcado = jdbc.queryForObject(
                    "SELECT coalesce(string_agg(t::text, E'\\n'), '') FROM \"" + tabla + "\" t", String.class);
            assertThat(volcado).as(tabla).doesNotContain(frase).doesNotContain(hex).doesNotContain(base64);
        }
        // Lo que sí queda en claro es solo metadato: nada del contenido.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE detalle LIKE ?", Long.class,
                "%" + frase + "%")).isZero();

        assertThat(salida.getAll()).doesNotContain(frase).doesNotContain("detalle de la primera pregunta");
    }

    @Test
    void elMismoTextoCifraDistintoCadaVez() throws Exception {
        Persona p = suscrita();
        long a = crearCaso(p, "Texto idéntico");
        long b = crearCaso(p, "Texto idéntico");
        byte[] datosA = jdbc.queryForObject("SELECT titulo_cifrado FROM caso WHERE id = ?", byte[].class, a);
        byte[] datosB = jdbc.queryForObject("SELECT titulo_cifrado FROM caso WHERE id = ?", byte[].class, b);
        assertThat(datosA).isNotEqualTo(datosB);
        assertThat(jdbc.queryForObject("SELECT length(iv) FROM mensaje WHERE caso_id = ? AND autor = 'user'",
                Integer.class, a)).isEqualTo(12);
    }

    // ------------------------------------------------------------ datos alterados

    @Test
    void filasCifradasIntercambiadasEntreCasosOUsuariosDanUn500Generico() throws Exception {
        Persona a = suscrita();
        Persona b = suscrita();
        long a1 = crearCaso(a, "Pregunta A uno");
        long a2 = crearCaso(a, "Pregunta A dos");
        long b1 = crearCaso(b, "Pregunta de B");
        estado(a.nav().get("/api/casos/" + a1), 200);

        // Entre casos del mismo usuario.
        intercambiarMensajes(primerMensajeDeUsuario(a1), primerMensajeDeUsuario(a2));
        for (long caso : List.of(a1, a2)) {
            MvcResult r = a.nav().get("/api/casos/" + caso);
            estado(r, 500);
            assertThat(ClientePrueba.texto(r)).isEqualTo(ERROR_GENERICO);
        }
        // Entre usuarios.
        intercambiarMensajes(primerMensajeDeUsuario(a1), primerMensajeDeUsuario(b1));
        for (Persona p : List.of(a, b)) {
            long caso = p == a ? a1 : b1;
            MvcResult r = p.nav().get("/api/casos/" + caso);
            estado(r, 500);
            assertThat(ClientePrueba.texto(r)).isEqualTo(ERROR_GENERICO);
        }
    }

    @Test
    void titulosIntercambiadosOBitsAlteradosDanUn500Generico() throws Exception {
        Persona a = suscrita();
        long a1 = crearCaso(a, "Título uno");
        long a2 = crearCaso(a, "Título dos");
        estado(a.nav().get("/api/casos"), 200);

        intercambiarTitulos(a1, a2);
        MvcResult lista = a.nav().get("/api/casos");
        estado(lista, 500);
        assertThat(ClientePrueba.texto(lista)).isEqualTo(ERROR_GENERICO);
        estado(a.nav().get("/api/casos/" + a1), 500);
        intercambiarTitulos(a1, a2); // se deshace
        estado(a.nav().get("/api/casos"), 200);

        jdbc.update("UPDATE mensaje SET texto_cifrado = set_byte(texto_cifrado, 0, get_byte(texto_cifrado, 0) # 1) "
                + "WHERE caso_id = ?", a1);
        MvcResult alterado = a.nav().get("/api/casos/" + a1);
        estado(alterado, 500);
        assertThat(ClientePrueba.texto(alterado)).isEqualTo(ERROR_GENERICO);
        estado(a.nav().get("/api/casos/" + a2), 200);
    }

    @Test
    void conElHistorialAlteradoNoSeEnvianNiRegeneranMensajes() throws Exception {
        Persona a = suscrita();
        long a1 = crearCaso(a, "Primero");
        long a2 = crearCaso(a, "Segundo");
        intercambiarMensajes(primerMensajeDeUsuario(a1), primerMensajeDeUsuario(a2));
        int llamadas = motor.llamadas().size();

        MvcResult enviado = a.nav().post("/api/casos/" + a1 + "/mensajes", texto("Nueva"));
        estado(enviado, 500);
        assertThat(ClientePrueba.texto(enviado)).isEqualTo(ERROR_GENERICO);
        estado(a.nav().post("/api/casos/" + a1 + "/regenerar", Map.of()), 500);
        assertThat(autoresEnBase(a1)).containsExactly("user", "model");
        assertThat(motor.llamadas()).hasSize(llamadas);
    }

    // ------------------------------------------------------------ llave cerrada durante la petición

    @Test
    void siLaLlaveSeCierraDuranteLaPeticionEs401YNoQuedaNada() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "Pregunta previa");
        LlaveAbierta llave = (LlaveAbierta) p.nav().sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);

        // Un cierre de sesión en paralelo mientras el motor responde.
        motor.gancho(llave::close);
        MvcResult r = p.nav().post("/api/casos/" + casoId + "/mensajes", texto("Se cerrará la sesión"));
        estado(r, 401);
        assertThat(ClientePrueba.texto(r)).isEqualTo("{\"error\":\"Debes iniciar sesión para continuar.\"}");
        assertThat(autoresEnBase(casoId)).containsExactly("user", "model");

        // Sesión nueva; ahora con un caso nuevo.
        ClientePrueba otro = cliente();
        estado(otro.login(p.cuenta().email(), p.cuenta().password()), 200);
        LlaveAbierta llave2 = (LlaveAbierta) otro.sesion().getAttribute(Autenticar.ATRIBUTO_LLAVE);
        motor.gancho(llave2::close);
        MvcResult nuevo = otro.post("/api/casos", texto("Caso que no llega a guardarse"));
        estado(nuevo, 401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM caso WHERE usuario_id = ?", Long.class, p.id()))
                .isEqualTo(1);
    }

    // ------------------------------------------------------------ continuidad de la llave

    @Test
    void trasRecuperarLaContrasenaConElCodigoElHistorialSigueLegible() throws Exception {
        String frase = "Consulta previa a la recuperación " + UUID.randomUUID();
        Persona p = suscrita();
        long casoId = crearCaso(p, frase);
        estado(p.nav().patch("/api/casos/" + casoId, Map.of("titulo", "Título " + frase)), 200);

        ClientePrueba anonimo = cliente();
        MvcResult recuperacion = anonimo.post("/api/auth/recuperar", Map.of(
                "email", p.cuenta().email(), "codigo", p.cuenta().codigo(),
                "password", NUEVA, "password_confirmacion", NUEVA));
        estado(recuperacion, 200);
        // La sesión anterior murió.
        estado(p.nav().get("/api/casos"), 401);

        ClientePrueba nuevo = cliente();
        estado(nuevo.login(p.cuenta().email(), NUEVA), 200);
        Persona despues = new Persona(nuevo, p.cuenta(), p.id());
        assertThat(abrir(despues, casoId).get("titulo").asString()).isEqualTo("Título " + frase);
        assertThat(hilo(despues, casoId)).containsExactly("user:" + frase, "model:RESPUESTA a: " + frase);
        estado(nuevo.post("/api/casos/" + casoId + "/mensajes", texto("Seguimos")), 200);
        assertThat(motor.ultima().contexto()).hasSize(2);
    }

    @Test
    void trasCambiarLaContrasenaElHistorialSigueLegibleEnLaSesionActualYEnLasNuevas() throws Exception {
        String frase = "Consulta previa al cambio " + UUID.randomUUID();
        Persona p = suscrita();
        long casoId = crearCaso(p, frase);

        MvcResult cambio = p.nav().post("/api/auth/password", Map.of(
                "actual", p.cuenta().password(), "nueva", NUEVA, "confirmacion", NUEVA));
        estado(cambio, 200);
        assertThat(hilo(p, casoId)).containsExactly("user:" + frase, "model:RESPUESTA a: " + frase);
        estado(p.nav().post("/api/casos/" + casoId + "/mensajes", texto("Tras el cambio")), 200);

        ClientePrueba nuevo = cliente();
        estado(nuevo.login(p.cuenta().email(), NUEVA), 200);
        Persona despues = new Persona(nuevo, p.cuenta(), p.id());
        assertThat(hilo(despues, casoId)).hasSize(4).first().isEqualTo("user:" + frase);
        assertThat(abrir(despues, casoId).get("titulo").asString()).isEqualTo(frase);
    }
}
