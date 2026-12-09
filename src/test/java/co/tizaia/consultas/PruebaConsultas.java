package co.tizaia.consultas;

import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Base de las pruebas de consultas: motor espía, suscripciones y atajos de la API. */
@Import(MotorEspia.Configuracion.class)
public abstract class PruebaConsultas extends PruebaAcceso {

    @Autowired
    protected MotorEspia motor;

    @BeforeEach
    void restablecerMotor() {
        motor.restablecer();
    }

    /** Un usuario con su navegador ya autenticado. */
    protected record Persona(ClientePrueba nav, Cuenta cuenta, long id) {
    }

    /** Cuenta nueva SIN plan (rol pendiente). */
    protected Persona pendiente() throws Exception {
        ClientePrueba nav = cliente();
        Cuenta cuenta = nav.registrar();
        return new Persona(nav, cuenta, idDe(cuenta.email()));
    }

    /** Cuenta nueva con el plan básico vigente por 2 horas (dentro del máximo de 8 h de la sesión). */
    protected Persona suscrita() throws Exception {
        Persona p = pendiente();
        suscribir(p.id(), "basico", reloj.instant().plus(Duration.ofHours(2)));
        return p;
    }

    protected long idDe(String email) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
    }

    protected void suscribir(long usuarioId, String plan, Instant vence) {
        jdbc.update("INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado) "
                + "VALUES (?, ?, ?, ?, 'ACTIVA')", usuarioId, plan, Timestamp.from(reloj.instant()),
                Timestamp.from(vence));
    }

    // ------------------------------------------------------------ atajos de la API

    protected static Map<String, Object> texto(String texto) {
        return Map.of("texto", texto);
    }

    protected static void estado(MvcResult r, int esperado) throws Exception {
        org.assertj.core.api.Assertions.assertThat(r.getResponse().getStatus())
                .as("estado de la respuesta: %s", ClientePrueba.texto(r)).isEqualTo(esperado);
    }

    /** Crea un caso y devuelve su id. */
    protected long crearCaso(Persona p, String texto) throws Exception {
        MvcResult r = p.nav().post("/api/casos", texto(texto));
        estado(r, 201);
        return ClientePrueba.json(r).get("caso_id").asLong();
    }

    protected JsonNode abrir(Persona p, long casoId) throws Exception {
        MvcResult r = p.nav().get("/api/casos/" + casoId);
        estado(r, 200);
        return ClientePrueba.json(r);
    }

    /** Pares (autor, texto) del caso, en orden. */
    protected List<String> hilo(Persona p, long casoId) throws Exception {
        List<String> salida = new ArrayList<>();
        for (JsonNode m : abrir(p, casoId).get("mensajes")) {
            salida.add(m.get("autor").asString() + ":" + m.get("texto").asString());
        }
        return salida;
    }

    protected List<String> autoresEnBase(long casoId) {
        return jdbc.queryForList("SELECT autor FROM mensaje WHERE caso_id = ? ORDER BY id", String.class, casoId);
    }

    protected List<Long> idsEnBase(long casoId) {
        return jdbc.queryForList("SELECT id FROM mensaje WHERE caso_id = ? ORDER BY id", Long.class, casoId);
    }
}
