package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** API de consultas: flujo, formas JSON, validaciones, permisos, CSRF, rollback, regenerar y aislamiento. */
class ConsultasApiTest extends PruebaConsultas {

    private static final String NO_EXISTE = "{\"error\":\"Esa consulta no existe.\"}";
    private static final String ERROR_MOTOR = "{\"error\":\"No se pudo generar la respuesta. Intenta de nuevo.\"}";

    private static TreeSet<String> claves(JsonNode nodo) {
        return new TreeSet<>(nodo.propertyNames());
    }

    private static Instant instante(JsonNode nodo) {
        return Instant.parse(nodo.asString());
    }

    private static String cuerpo(MvcResult r) throws Exception {
        return ClientePrueba.texto(r);
    }

    private long contar(String tabla, long usuarioId) {
        String sql = tabla.equals("caso")
                ? "SELECT count(*) FROM caso WHERE usuario_id = ?"
                : "SELECT count(*) FROM mensaje m JOIN caso c ON c.id = m.caso_id WHERE c.usuario_id = ?";
        return jdbc.queryForObject(sql, Long.class, usuarioId);
    }

    // ------------------------------------------------------------ flujo y formas

    @Test
    void flujoCompletoCrearListarAbrirEnviarRenombrarValorarRegenerarYEliminar() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();

        MvcResult creado = nav.post("/api/casos", texto("¿Cómo actuar ante un caso de acoso?"));
        estado(creado, 201);
        JsonNode c = ClientePrueba.json(creado);
        long casoId = c.get("caso_id").asLong();
        assertThat(c.get("respuesta").get("autor").asString()).isEqualTo("model");
        assertThat(c.get("respuesta").get("texto").asString()).isEqualTo("RESPUESTA a: ¿Cómo actuar ante un caso de acoso?");

        JsonNode lista = ClientePrueba.json(nav.get("/api/casos"));
        assertThat(lista.get("casos")).hasSize(1);
        assertThat(lista.get("casos").get(0).get("id").asLong()).isEqualTo(casoId);
        assertThat(lista.get("casos").get(0).get("titulo").asString()).isEqualTo("¿Cómo actuar ante un caso de acoso?");

        JsonNode detalle = abrir(p, casoId);
        assertThat(detalle.get("mensajes")).hasSize(2);
        assertThat(detalle.get("mensajes").get(0).get("autor").asString()).isEqualTo("user");
        assertThat(detalle.get("mensajes").get(1).get("autor").asString()).isEqualTo("model");

        MvcResult enviado = nav.post("/api/casos/" + casoId + "/mensajes", texto("Segunda pregunta"));
        estado(enviado, 200);
        assertThat(ClientePrueba.json(enviado).get("respuesta").get("texto").asString())
                .isEqualTo("RESPUESTA a: Segunda pregunta");
        assertThat(abrir(p, casoId).get("mensajes")).hasSize(4);

        MvcResult renombrado = nav.patch("/api/casos/" + casoId, Map.of("titulo", "Acoso escolar"));
        estado(renombrado, 200);
        assertThat(ClientePrueba.json(renombrado).get("titulo").asString()).isEqualTo("Acoso escolar");
        assertThat(abrir(p, casoId).get("titulo").asString()).isEqualTo("Acoso escolar");

        long idRespuesta = abrir(p, casoId).get("mensajes").get(1).get("id").asLong();
        MvcResult valorada = nav.post("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", 1));
        estado(valorada, 200);
        assertThat(ClientePrueba.json(valorada).get("valoracion").asInt()).isEqualTo(1);
        assertThat(abrir(p, casoId).get("mensajes").get(1).get("valoracion").asInt()).isEqualTo(1);

        MvcResult regenerada = nav.post("/api/casos/" + casoId + "/regenerar", Map.of("usar_rag", false));
        estado(regenerada, 200);
        assertThat(abrir(p, casoId).get("mensajes")).hasSize(4);

        MvcResult eliminado = nav.delete("/api/casos/" + casoId);
        estado(eliminado, 200);
        assertThat(cuerpo(eliminado)).isEqualTo("{\"ok\":true}");
        assertThat(cuerpo(nav.get("/api/casos/" + casoId))).isEqualTo(NO_EXISTE);
        assertThat(ClientePrueba.json(nav.get("/api/casos")).get("casos")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mensaje WHERE caso_id = ?", Long.class, casoId)).isZero();
    }

    @Test
    void lasFormasJsonSonExactamenteLasQueLeeElFront() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        MvcResult creado = nav.post("/api/casos", Map.of("texto", "Consulta de forma", "usar_rag", true));
        estado(creado, 201);
        JsonNode c = ClientePrueba.json(creado);
        assertThat(claves(c)).containsExactly("caso_id", "respuesta");
        long casoId = c.get("caso_id").asLong();
        assertThat(claves(c.get("respuesta"))).containsExactly("autor", "creado", "fuentes", "id", "texto", "valoracion");
        assertThat(c.get("respuesta").get("valoracion").isNull()).isTrue();
        assertThat(c.get("respuesta").get("fuentes").isArray()).isTrue();
        assertThat(c.get("respuesta").get("fuentes")).isEmpty();

        JsonNode lista = ClientePrueba.json(nav.get("/api/casos"));
        assertThat(claves(lista)).containsExactly("casos");
        assertThat(claves(lista.get("casos").get(0))).containsExactly("actualizado", "creado", "id", "titulo");

        JsonNode detalle = abrir(p, casoId);
        assertThat(claves(detalle)).containsExactly("actualizado", "adjuntos", "creado", "documentos", "id",
                "mensajes", "titulo");
        assertThat(detalle.get("adjuntos")).isEmpty();
        assertThat(detalle.get("documentos")).isEmpty();
        assertThat(detalle.get("adjuntos").isArray()).isTrue();
        assertThat(detalle.get("documentos").isArray()).isTrue();
        for (JsonNode m : detalle.get("mensajes")) {
            assertThat(claves(m)).containsExactly("autor", "creado", "fuentes", "id", "texto", "valoracion");
        }
        assertThat(instante(detalle.get("creado"))).isEqualTo(reloj.instant());

        MvcResult enviado = nav.post("/api/casos/" + casoId + "/mensajes", Map.of("texto", "Otra", "usar_rag", false));
        estado(enviado, 200);
        assertThat(claves(ClientePrueba.json(enviado))).containsExactly("respuesta");

        MvcResult renombrado = nav.patch("/api/casos/" + casoId, Map.of("titulo", "T"));
        assertThat(claves(ClientePrueba.json(renombrado))).containsExactly("titulo");

        long idRespuesta = detalle.get("mensajes").get(1).get("id").asLong();
        MvcResult valorada = nav.post("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", -1));
        assertThat(cuerpo(valorada)).isEqualTo("{\"valoracion\":-1}");
        assertThat(cuerpo(nav.post("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", 0))))
                .isEqualTo("{\"valoracion\":null}");

        MvcResult regenerada = nav.post("/api/casos/" + casoId + "/regenerar", Map.of());
        assertThat(claves(ClientePrueba.json(regenerada))).containsExactly("respuesta");
    }

    @Test
    void elTituloInicialEsLaPrimeraLineaNoVaciaDe80CaracteresSinPartirPares() throws Exception {
        Persona p = suscrita();
        long a = crearCaso(p, "\n   \n  Primera línea útil   \nsegunda línea");
        assertThat(abrir(p, a).get("titulo").asString()).isEqualTo("Primera línea útil");
        long b = crearCaso(p, "a".repeat(79) + "😀😀 resto");
        assertThat(abrir(p, b).get("titulo").asString()).isEqualTo("a".repeat(79));
        long c = crearCaso(p, "x".repeat(300));
        assertThat(abrir(p, c).get("titulo").asString()).hasSize(80);
        // El texto completo se conserva en el mensaje.
        assertThat(abrir(p, c).get("mensajes").get(0).get("texto").asString()).hasSize(300);
    }

    @Test
    void laListaVaPorActualizadoDescYElTextoSeGuardaRecortado() throws Exception {
        Persona p = suscrita();
        long a = crearCaso(p, "Caso A");
        reloj.avanzar(Duration.ofMinutes(5));
        long b = crearCaso(p, "  Caso B  ");
        assertThat(abrir(p, b).get("mensajes").get(0).get("texto").asString()).isEqualTo("Caso B");
        assertThat(ids(ClientePrueba.json(p.nav().get("/api/casos")))).containsExactly(b, a);
        reloj.avanzar(Duration.ofMinutes(5));
        estado(p.nav().post("/api/casos/" + a + "/mensajes", texto("más")), 200);
        assertThat(ids(ClientePrueba.json(p.nav().get("/api/casos")))).containsExactly(a, b);
    }

    private static List<Long> ids(JsonNode lista) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode c : lista.get("casos")) {
            ids.add(c.get("id").asLong());
        }
        return ids;
    }

    @Test
    void actualizadoCambiaAlEnviarYRegenerarPeroNoAlRenombrarNiValorar() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        Instant t0 = reloj.instant();
        long casoId = crearCaso(p, "Pregunta");
        assertThat(instante(abrir(p, casoId).get("actualizado"))).isEqualTo(t0);

        reloj.avanzar(Duration.ofMinutes(10));
        estado(nav.patch("/api/casos/" + casoId, Map.of("titulo", "Otro")), 200);
        assertThat(instante(abrir(p, casoId).get("actualizado"))).isEqualTo(t0);

        reloj.avanzar(Duration.ofMinutes(10));
        long idRespuesta = abrir(p, casoId).get("mensajes").get(1).get("id").asLong();
        estado(nav.post("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", 1)), 200);
        assertThat(instante(abrir(p, casoId).get("actualizado"))).isEqualTo(t0);
        assertThat(instante(abrir(p, casoId).get("creado"))).isEqualTo(t0);

        reloj.avanzar(Duration.ofMinutes(10));
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto("Otra")), 200);
        assertThat(instante(abrir(p, casoId).get("actualizado"))).isEqualTo(reloj.instant());

        Instant antesDeRegenerar = reloj.instant();
        reloj.avanzar(Duration.ofMinutes(10));
        estado(nav.post("/api/casos/" + casoId + "/regenerar", Map.of()), 200);
        assertThat(instante(abrir(p, casoId).get("actualizado"))).isEqualTo(reloj.instant())
                .isAfter(antesDeRegenerar);
        assertThat(instante(abrir(p, casoId).get("creado"))).isEqualTo(t0);
    }

    // ------------------------------------------------------------ validaciones

    @Test
    void validaElTextoYElTitulo() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        for (String malo : List.of("", "   ", "\n\t ", "x".repeat(8001), "con\u0000nulo")) {
            MvcResult r = nav.post("/api/casos", texto(malo));
            estado(r, 400);
            JsonNode j = ClientePrueba.json(r);
            assertThat(j.get("campos").propertyNames()).containsExactly("texto");
            assertThat(cuerpo(r)).doesNotContain("x".repeat(100));
        }
        // Sin campo, nulo y sin cuerpo útil.
        estado(nav.post("/api/casos", Map.of()), 400);
        estado(nav.post("/api/casos", "{\"texto\":null}"), 400);
        estado(nav.post("/api/casos", "no es json"), 400);
        assertThat(contar("caso", p.id())).isZero();

        // Sustitutos sueltos: 400, nunca 500.
        estado(nav.post("/api/casos", "{\"texto\":\"hola \\ud800 fin\"}"), 400);
        estado(nav.post("/api/casos", "{\"texto\":\"\\udc00\"}"), 400);
        assertThat(contar("caso", p.id())).isZero();

        estado(nav.post("/api/casos", texto("x".repeat(8000))), 201);
        long casoId = crearCaso(p, "Pregunta con 😀 emoji");
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto(" ")), 400);
        estado(nav.post("/api/casos/" + casoId + "/mensajes", "{\"texto\":\"\\ud83d\"}"), 400);
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto("x".repeat(8001))), 400);

        for (String malo : List.of("", "  \n ", "a".repeat(121), "t\u0000t")) {
            MvcResult r = nav.patch("/api/casos/" + casoId, Map.of("titulo", malo));
            estado(r, 400);
            assertThat(ClientePrueba.json(r).get("campos").propertyNames()).containsExactly("titulo");
        }
        estado(nav.patch("/api/casos/" + casoId, "{\"titulo\":\"\\ud800\"}"), 400);
        estado(nav.patch("/api/casos/" + casoId, Map.of()), 400);
        MvcResult colapsado = nav.patch("/api/casos/" + casoId, Map.of("titulo", "  Mi    título \n largo  "));
        estado(colapsado, 200);
        assertThat(ClientePrueba.json(colapsado).get("titulo").asString()).isEqualTo("Mi título largo");
        estado(nav.patch("/api/casos/" + casoId, Map.of("titulo", "a".repeat(120))), 200);
        // Nada de lo rechazado dejó mensajes extra.
        assertThat(abrir(p, casoId).get("mensajes")).hasSize(2);
    }

    @Test
    void validaLaValoracion() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        long casoId = crearCaso(p, "Pregunta");
        JsonNode mensajes = abrir(p, casoId).get("mensajes");
        long idUsuario = mensajes.get(0).get("id").asLong();
        long idModelo = mensajes.get(1).get("id").asLong();
        String url = "/api/mensajes/" + idModelo + "/valoracion";

        for (Object malo : List.of(2, -2, 99)) {
            MvcResult r = nav.post(url, Map.of("valor", malo));
            estado(r, 400);
            assertThat(ClientePrueba.json(r).get("campos").propertyNames()).containsExactly("valor");
        }
        estado(nav.post(url, Map.of()), 400);
        estado(nav.post(url, "{\"valor\":null}"), 400);
        estado(nav.post(url, "{\"valor\":\"uno\"}"), 400);

        MvcResult mensajeDeUsuario = nav.post("/api/mensajes/" + idUsuario + "/valoracion", Map.of("valor", 1));
        estado(mensajeDeUsuario, 409);
        assertThat(cuerpo(mensajeDeUsuario)).isEqualTo("{\"error\":\"Solo se valoran respuestas.\"}");

        assertThat(ClientePrueba.json(nav.post(url, Map.of("valor", 1))).get("valoracion").asInt()).isEqualTo(1);
        assertThat(ClientePrueba.json(nav.post(url, Map.of("valor", -1))).get("valoracion").asInt()).isEqualTo(-1);
        assertThat(ClientePrueba.json(nav.post(url, Map.of("valor", 0))).get("valoracion").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT valoracion FROM mensaje WHERE id = ?", Integer.class, idModelo)).isNull();
    }

    @Test
    void unIdNoNumericoONoPositivoEsUn404IgualQueUnoAjeno() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        for (String id : List.of("abc", "0", "-5", "99999999999999999999", "1e3", "+5", "9999999999")) {
            assertThat(cuerpo(nav.get("/api/casos/" + id))).as(id).isEqualTo(NO_EXISTE);
            estado(nav.get("/api/casos/" + id), 404);
            estado(nav.patch("/api/casos/" + id, Map.of("titulo", "x")), 404);
            estado(nav.delete("/api/casos/" + id), 404);
            estado(nav.post("/api/casos/" + id + "/mensajes", texto("hola")), 404);
            estado(nav.post("/api/casos/" + id + "/regenerar", Map.of()), 404);
            MvcResult v = nav.post("/api/mensajes/" + id + "/valoracion", Map.of("valor", 1));
            estado(v, 404);
            assertThat(cuerpo(v)).isEqualTo(NO_EXISTE);
        }
        assertThat(motor.llamadas()).isEmpty();
    }

    // ------------------------------------------------------------ permisos, plan y CSRF

    @Test
    void sinSesionTodoEs401() throws Exception {
        ClientePrueba anonimo = cliente();
        estado(anonimo.get("/api/casos"), 401);
        estado(anonimo.get("/api/casos/1"), 401);
        estado(anonimo.post("/api/mensajes/1/valoracion", Map.of("valor", 1)), 401);
    }

    @Test
    void sinPlanElHistorialSeLeePeroCrearYEnviarSon402() throws Exception {
        Persona p = pendiente();
        ClientePrueba nav = p.nav();
        MvcResult lista = nav.get("/api/casos");
        estado(lista, 200);
        assertThat(cuerpo(lista)).isEqualTo("{\"casos\":[]}");

        for (MvcResult r : List.of(nav.post("/api/casos", texto("Hola")),
                nav.post("/api/casos/1/mensajes", texto("Hola")),
                nav.post("/api/casos/1/regenerar", Map.of()))) {
            estado(r, 402);
            assertThat(cuerpo(r)).isEqualTo("{\"error\":\"Necesitas un plan activo para hacer consultas.\"}");
        }
        assertThat(motor.llamadas()).isEmpty();
        assertThat(contar("caso", p.id())).isZero();
    }

    @Test
    void alVencerElPlanSeLeeRenombraYBorraPeroNoSeConsulta() throws Exception {
        Persona p = pendiente();
        Instant vence = reloj.instant().plus(Duration.ofHours(2));
        suscribir(p.id(), "basico", vence);
        ClientePrueba nav = p.nav();
        long casoId = crearCaso(p, "Antes del vencimiento");
        long otro = crearCaso(p, "Para borrar");
        long idRespuesta = abrir(p, casoId).get("mensajes").get(1).get("id").asLong();

        reloj.fijar(vence.minusSeconds(1));
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto("Aún vigente")), 200);

        reloj.fijar(vence);
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto("Vencido")), 402);
        estado(nav.post("/api/casos", texto("Vencido")), 402);
        estado(nav.post("/api/casos/" + casoId + "/regenerar", Map.of()), 402);

        assertThat(abrir(p, casoId).get("mensajes")).hasSize(4);
        estado(nav.get("/api/casos"), 200);
        estado(nav.patch("/api/casos/" + casoId, Map.of("titulo", "Renombrada sin plan")), 200);
        estado(nav.post("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", 1)), 200);
        estado(nav.delete("/api/casos/" + otro), 200);
        assertThat(abrir(p, casoId).get("titulo").asString()).isEqualTo("Renombrada sin plan");
        assertThat(ids(ClientePrueba.json(nav.get("/api/casos")))).containsExactly(casoId);
    }

    @Test
    void lasEscriturasSinTokenCsrfSon403YNoHacenNada() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        long casoId = crearCaso(p, "Pregunta");
        int llamadas = motor.llamadas().size();
        long idRespuesta = abrir(p, casoId).get("mensajes").get(1).get("id").asLong();

        List<MvcResult> rechazadas = List.of(
                nav.postSinCsrf("/api/casos", texto("Nueva")),
                nav.postSinCsrf("/api/casos/" + casoId + "/mensajes", texto("Otra")),
                nav.postSinCsrf("/api/casos/" + casoId + "/regenerar", Map.of()),
                nav.postSinCsrf("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", 1)),
                nav.patchSinCsrf("/api/casos/" + casoId, Map.of("titulo", "Hackeado")),
                nav.deleteSinCsrf("/api/casos/" + casoId));
        for (MvcResult r : rechazadas) {
            estado(r, 403);
            assertThat(ClientePrueba.json(r).get("error").asString())
                    .isEqualTo("Tu sesión cambió. Recarga la página e intenta de nuevo.");
        }
        assertThat(motor.llamadas()).hasSize(llamadas);
        JsonNode detalle = abrir(p, casoId);
        assertThat(detalle.get("titulo").asString()).isEqualTo("Pregunta");
        assertThat(detalle.get("mensajes")).hasSize(2);
        assertThat(detalle.get("mensajes").get(1).get("valoracion").isNull()).isTrue();
        assertThat(contar("caso", p.id())).isEqualTo(1);
    }

    // ------------------------------------------------------------ rollback

    @Test
    void siElMotorEstaOcupadoResponde503ySinRastro() throws Exception {
        Persona p = suscrita();
        motor.ocupado(true);
        MvcResult r = p.nav().post("/api/casos", texto("Pregunta con motor ocupado"));
        estado(r, 503);
        assertThat(cuerpo(r)).isEqualTo("{\"error\":\"" + ServicioConsultas.MENSAJE_MOTOR_OCUPADO + "\"}");
        assertThat(contar("caso", p.id())).isZero();
        motor.ocupado(false);
    }

    @Test
    void siElMotorFallaEnUnCasoNuevoNoQuedaNada() throws Exception {
        Persona p = suscrita();
        motor.fallar(true);
        MvcResult r = p.nav().post("/api/casos", texto("Pregunta que no se guardará"));
        estado(r, 502);
        assertThat(cuerpo(r)).isEqualTo(ERROR_MOTOR);
        assertThat(contar("caso", p.id())).isZero();
        assertThat(contar("mensaje", p.id())).isZero();
        assertThat(ClientePrueba.json(p.nav().get("/api/casos")).get("casos")).isEmpty();

        motor.fallar(false);
        motor.vacio(true);
        MvcResult vacio = p.nav().post("/api/casos", texto("Pregunta con motor vacío"));
        estado(vacio, 502);
        assertThat(cuerpo(vacio)).isEqualTo(ERROR_MOTOR);
        assertThat(contar("caso", p.id())).isZero();

        motor.vacio(false);
        crearCaso(p, "Ahora sí");
        assertThat(contar("caso", p.id())).isEqualTo(1);
        assertThat(contar("mensaje", p.id())).isEqualTo(2);
    }

    @Test
    void siElMotorFallaEnUnCasoExistenteLaPreguntaNoQuedaGuardada() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "Pregunta inicial");
        reloj.avanzar(Duration.ofMinutes(5));
        Instant actualizado = instante(abrir(p, casoId).get("actualizado"));
        byte[] ivAntes = jdbc.queryForObject(
                "SELECT iv FROM mensaje WHERE caso_id = ? ORDER BY id DESC LIMIT 1", byte[].class, casoId);

        motor.fallar(true);
        for (MvcResult r : List.of(
                p.nav().post("/api/casos/" + casoId + "/mensajes", texto("No debe quedar")),
                p.nav().post("/api/casos/" + casoId + "/regenerar", Map.of()))) {
            estado(r, 502);
            assertThat(cuerpo(r)).isEqualTo(ERROR_MOTOR);
        }
        motor.fallar(false);
        motor.vacio(true);
        estado(p.nav().post("/api/casos/" + casoId + "/mensajes", texto("Tampoco")), 502);
        estado(p.nav().post("/api/casos/" + casoId + "/regenerar", Map.of()), 502);

        JsonNode detalle = abrir(p, casoId);
        assertThat(detalle.get("mensajes")).hasSize(2);
        assertThat(instante(detalle.get("actualizado"))).isEqualTo(actualizado);
        assertThat(detalle.get("mensajes").get(1).get("texto").asString()).isEqualTo("RESPUESTA a: Pregunta inicial");
        assertThat(jdbc.queryForObject("SELECT iv FROM mensaje WHERE caso_id = ? ORDER BY id DESC LIMIT 1",
                byte[].class, casoId)).isEqualTo(ivAntes);
    }

    // ------------------------------------------------------------ regenerar

    @Test
    void regenerarSobrescribeSoloLaUltimaRespuestaConIvNuevoYSinValoracion() throws Exception {
        Persona p = suscrita();
        ClientePrueba nav = p.nav();
        long casoId = crearCaso(p, "P1");
        estado(nav.post("/api/casos/" + casoId + "/mensajes", texto("P2")), 200);
        List<Long> ids = idsEnBase(casoId);
        assertThat(ids).hasSize(4);
        long primera = ids.get(1);
        long ultima = ids.get(3);
        estado(nav.post("/api/mensajes/" + primera + "/valoracion", Map.of("valor", 1)), 200);
        estado(nav.post("/api/mensajes/" + ultima + "/valoracion", Map.of("valor", -1)), 200);

        Map<String, Object> primeraAntes = jdbc.queryForMap(
                "SELECT iv, texto_cifrado, valoracion FROM mensaje WHERE id = ?", primera);
        Map<String, Object> ultimaAntes = jdbc.queryForMap(
                "SELECT iv, texto_cifrado, valoracion FROM mensaje WHERE id = ?", ultima);
        motor.restablecer();
        reloj.avanzar(Duration.ofMinutes(3));

        MvcResult r = nav.post("/api/casos/" + casoId + "/regenerar", Map.of("usar_rag", true));
        estado(r, 200);
        JsonNode respuesta = ClientePrueba.json(r).get("respuesta");
        assertThat(respuesta.get("id").asLong()).isEqualTo(ultima);
        assertThat(respuesta.get("autor").asString()).isEqualTo("model");
        assertThat(respuesta.get("valoracion").isNull()).isTrue();
        assertThat(respuesta.get("texto").asString()).isEqualTo("RESPUESTA a: P2");

        assertThat(idsEnBase(casoId)).isEqualTo(ids);
        Map<String, Object> ultimaDespues = jdbc.queryForMap(
                "SELECT iv, texto_cifrado, valoracion FROM mensaje WHERE id = ?", ultima);
        assertThat((byte[]) ultimaDespues.get("iv")).isNotEqualTo((byte[]) ultimaAntes.get("iv"));
        assertThat((byte[]) ultimaDespues.get("texto_cifrado")).isNotEqualTo((byte[]) ultimaAntes.get("texto_cifrado"));
        assertThat(ultimaDespues.get("valoracion")).isNull();
        // La respuesta anterior no se toca.
        Map<String, Object> primeraDespues = jdbc.queryForMap(
                "SELECT iv, texto_cifrado, valoracion FROM mensaje WHERE id = ?", primera);
        assertThat((byte[]) primeraDespues.get("iv")).isEqualTo((byte[]) primeraAntes.get("iv"));
        assertThat((byte[]) primeraDespues.get("texto_cifrado")).isEqualTo((byte[]) primeraAntes.get("texto_cifrado"));
        assertThat(primeraDespues.get("valoracion")).isEqualTo(primeraAntes.get("valoracion"));

        // Contexto: lo anterior a la última pregunta, y la última pregunta.
        assertThat(motor.llamadas()).hasSize(1);
        assertThat(motor.ultima().pregunta()).isEqualTo("P2");
        assertThat(motor.ultima().contexto()).containsExactly(
                new Turno("user", "P1"), new Turno("model", "RESPUESTA a: P1"));
        JsonNode ultimaVista = abrir(p, casoId).get("mensajes").get(3);
        assertThat(ultimaVista.get("valoracion").isNull()).isTrue();
        assertThat(abrir(p, casoId).get("mensajes").get(1).get("valoracion").asInt()).isEqualTo(1);
    }

    @Test
    void regenerarConUnaSolaPreguntaUsaContextoVacio() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "Única");
        motor.restablecer();
        estado(p.nav().post("/api/casos/" + casoId + "/regenerar", Map.of()), 200);
        assertThat(motor.ultima().contexto()).isEmpty();
        assertThat(motor.ultima().pregunta()).isEqualTo("Única");
    }

    @Test
    void regenerarEs409SiElUltimoMensajeNoEsDelModelo() throws Exception {
        Persona p = suscrita();
        long casoId = crearCaso(p, "Pregunta");
        // Estado imposible por la API: una pregunta sin respuesta al final del caso.
        jdbc.update("INSERT INTO mensaje (id, caso_id, autor, iv, texto_cifrado, creado) "
                        + "VALUES (nextval('seq_mensaje'), ?, 'user', ?, ?, now())",
                casoId, new byte[12], new byte[32]);
        motor.restablecer();
        MvcResult r = p.nav().post("/api/casos/" + casoId + "/regenerar", Map.of());
        estado(r, 409);
        assertThat(ClientePrueba.json(r).get("error").asString()).isNotBlank();
        assertThat(motor.llamadas()).isEmpty();
        assertThat(autoresEnBase(casoId)).containsExactly("user", "model", "user");
    }

    // ------------------------------------------------------------ aislamiento

    @Test
    void otroUsuarioYElAdminNoVenNiTocanLaConsultaAjena() throws Exception {
        Persona dueno = suscrita();
        Persona intruso = suscrita();
        Persona admin = suscrita();
        jdbc.update("UPDATE usuario SET rol = 'admin' WHERE id = ?", admin.id());

        long casoId = crearCaso(dueno, "Confidencial del dueño");
        long idRespuesta = abrir(dueno, casoId).get("mensajes").get(1).get("id").asLong();
        long idUsuario = abrir(dueno, casoId).get("mensajes").get(0).get("id").asLong();
        int llamadas = motor.llamadas().size();
        Map<String, Object> filaAntes = jdbc.queryForMap(
                "SELECT titulo_iv, titulo_cifrado, actualizado FROM caso WHERE id = ?", casoId);

        for (Persona atacante : List.of(intruso, admin)) {
            ClientePrueba nav = atacante.nav();
            long inexistente = casoId + 1_000_000;
            List<MvcResult> ajenos = List.of(
                    nav.get("/api/casos/" + casoId),
                    nav.patch("/api/casos/" + casoId, Map.of("titulo", "Robado")),
                    nav.delete("/api/casos/" + casoId),
                    nav.post("/api/casos/" + casoId + "/mensajes", texto("Intrusión")),
                    nav.post("/api/casos/" + casoId + "/regenerar", Map.of()),
                    nav.post("/api/mensajes/" + idRespuesta + "/valoracion", Map.of("valor", 1)),
                    nav.post("/api/mensajes/" + idUsuario + "/valoracion", Map.of("valor", 1)));
            List<MvcResult> inexistentes = List.of(
                    nav.get("/api/casos/" + inexistente),
                    nav.patch("/api/casos/" + inexistente, Map.of("titulo", "Robado")),
                    nav.delete("/api/casos/" + inexistente),
                    nav.post("/api/casos/" + inexistente + "/mensajes", texto("Intrusión")),
                    nav.post("/api/casos/" + inexistente + "/regenerar", Map.of()),
                    nav.post("/api/mensajes/" + (idRespuesta + 1_000_000) + "/valoracion", Map.of("valor", 1)),
                    nav.post("/api/mensajes/" + (idUsuario + 1_000_000) + "/valoracion", Map.of("valor", 1)));
            for (int i = 0; i < ajenos.size(); i++) {
                estado(ajenos.get(i), 404);
                assertThat(cuerpo(ajenos.get(i))).as("operación %d", i).isEqualTo(cuerpo(inexistentes.get(i)))
                        .isEqualTo(NO_EXISTE);
            }
            assertThat(ClientePrueba.json(nav.get("/api/casos")).get("casos")).isEmpty();
        }
        assertThat(motor.llamadas()).hasSize(llamadas);

        // El dueño conserva todo intacto.
        JsonNode detalle = abrir(dueno, casoId);
        assertThat(detalle.get("titulo").asString()).isEqualTo("Confidencial del dueño");
        assertThat(detalle.get("mensajes")).hasSize(2);
        assertThat(detalle.get("mensajes").get(1).get("valoracion").isNull()).isTrue();
        Map<String, Object> filaDespues = jdbc.queryForMap(
                "SELECT titulo_iv, titulo_cifrado, actualizado FROM caso WHERE id = ?", casoId);
        assertThat((byte[]) filaDespues.get("titulo_cifrado")).isEqualTo((byte[]) filaAntes.get("titulo_cifrado"));
        assertThat(filaDespues.get("actualizado")).isEqualTo(filaAntes.get("actualizado"));
    }
}
