package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.soporte.ClientePrueba;
import co.tizaia.soporte.ClientePrueba.Cuenta;
import co.tizaia.soporte.PruebaAcceso;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

/** POST /api/auth/login: respuestas, destinos, limite de intentos, suspension y fijacion de sesion. */
class LoginTest extends PruebaAcceso {

    private static final String MENSAJE = "Correo o contraseña incorrectos.";

    @Autowired
    private SesionesActivas sesionesActivas;

    private long idDe(String email) {
        return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", Long.class, email);
    }

    private void darPlan(long usuarioId, String plan, Instant vence) {
        jdbc.update("INSERT INTO suscripcion (usuario_id, plan_codigo, inicio, vence_en, estado) VALUES (?, ?, ?, ?, 'ACTIVA')",
                usuarioId, plan, Timestamp.from(reloj.instant()), Timestamp.from(vence));
    }

    private Cuenta nueva() throws Exception {
        return cliente().registrar();
    }

    @Test
    void loginCorrectoDevuelveSiguienteSegunElRol() throws Exception {
        Cuenta pendiente = nueva();
        MvcResult r = cliente().login(pendiente.email(), pendiente.password());
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(r).get("siguiente").asString()).isEqualTo("/planes");

        Cuenta conPlan = nueva();
        darPlan(idDe(conPlan.email()), "basico", reloj.instant().plus(Duration.ofDays(30)));
        assertThat(ClientePrueba.json(cliente().login(conPlan.email(), conPlan.password())).get("siguiente").asString())
                .isEqualTo("/app");

        Cuenta admin = nueva();
        jdbc.update("UPDATE usuario SET rol = 'admin' WHERE email = ?", admin.email());
        assertThat(ClientePrueba.json(cliente().login(admin.email(), admin.password())).get("siguiente").asString())
                .isEqualTo("/admin");
    }

    @Test
    void loginAceptaElCorreoEnMayusculas() throws Exception {
        Cuenta c = nueva();
        assertThat(cliente().login(c.email().toUpperCase(), c.password()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void errorInexistenteYErradaResponden401IdenticoConElMismoCuerpo() throws Exception {
        Cuenta existente = nueva();
        Cuenta suspendida = nueva();
        jdbc.update("UPDATE usuario SET estado = 'suspendido' WHERE email = ?", suspendida.email());

        MvcResult errada = cliente().login(existente.email(), "Otra-Clave-9999");
        MvcResult inexistente = cliente().login(ClientePrueba.emailUnico(), "Otra-Clave-9999");
        MvcResult suspendidaConClaveErrada = cliente().login(suspendida.email(), "Otra-Clave-9999");

        for (MvcResult r : List.of(errada, inexistente, suspendidaConClaveErrada)) {
            assertThat(r.getResponse().getStatus()).isEqualTo(401);
            assertThat(ClientePrueba.texto(r)).isEqualTo(ClientePrueba.texto(errada));
            assertThat(ClientePrueba.json(r).get("error").asString()).isEqualTo(MENSAJE);
            assertThat(ClientePrueba.json(r).has("campos")).isFalse();
        }
        // La contrasena errada no abre sesion.
        ClientePrueba c = cliente();
        c.login(existente.email(), "Otra-Clave-9999");
        assertThat(c.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void cuentaSuspendidaEntraSoloEnModoLectura() throws Exception {
        Cuenta suspendida = nueva();
        jdbc.update("UPDATE usuario SET estado = 'suspendido' WHERE email = ?", suspendida.email());

        ClientePrueba c = cliente();
        MvcResult login = c.login(suspendida.email(), suspendida.password());
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        assertThat(ClientePrueba.json(login).get("siguiente").asString()).isEqualTo("/app");

        var yo = ClientePrueba.json(c.get("/api/auth/yo"));
        assertThat(yo.get("suspendida").asBoolean()).isTrue();
        assertThat(yo.get("permisos").toString()).isEqualTo("[\"cuenta.ver\",\"historial.ver\"]");
        assertThat(c.get("/api/casos").getResponse().getStatus()).isEqualTo(200);
        assertThat(c.post("/api/casos", java.util.Map.of("texto", "Consulta nueva")).getResponse().getStatus())
                .isIn(402, 403); // sin plan responde 402; con plan y suspendida, 403
    }

    @Test
    void loginRegistraEventosOkYFallido() throws Exception {
        Cuenta c = nueva();
        ClientePrueba nav = cliente();
        nav.login(c.email(), "Otra-Clave-9999");
        nav.login(c.email(), c.password());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'login.fallido' AND email = ? AND ip = ?",
                Integer.class, c.email(), nav.ip())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'login.ok' AND usuario_id = ?",
                Integer.class, idDe(c.email()))).isEqualTo(1);
    }

    @Test
    void camposVaciosOMalFormadosSon400SinContarIntento() throws Exception {
        ClientePrueba nav = cliente();
        for (int i = 0; i < 10; i++) {
            MvcResult r = nav.post("/api/auth/login", Map.of("email", "no-es-correo", "password", ""));
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            assertThat(ClientePrueba.json(r).get("campos").get("email").asString()).isEqualTo("Escribe un correo válido.");
            assertThat(ClientePrueba.json(r).get("campos").get("password").asString()).isEqualTo("Escribe tu contraseña.");
        }
        Cuenta c = nueva();
        assertThat(nav.login(c.email(), c.password()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void contrasenaDeMasDe72BytesNoLanzaYCuentaComoFallo() throws Exception {
        Cuenta c = nueva();
        ClientePrueba nav = cliente();
        MvcResult r = nav.login(c.email(), "a1".repeat(60));
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(ClientePrueba.json(r).get("error").asString()).isEqualTo(MENSAJE);
        // Cuenta como fallo: tras 4 mas, el sexto intento ya esta bloqueado.
        for (int i = 0; i < 4; i++) {
            assertThat(nav.login(c.email(), "a1".repeat(60)).getResponse().getStatus()).isEqualTo(401);
        }
        assertThat(nav.login(c.email(), c.password()).getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void elSextoIntentoSeBloqueaYSeLiberaALos15Minutos() throws Exception {
        Cuenta c = nueva();
        // Cada intento viene de una IP distinta: el tope es del correo, exista o no.
        for (int i = 0; i < 5; i++) {
            assertThat(cliente().login(c.email(), "Otra-Clave-9999").getResponse().getStatus()).isEqualTo(401);
        }
        ClientePrueba bloqueado = cliente();
        MvcResult sexto = bloqueado.login(c.email(), c.password());
        assertThat(sexto.getResponse().getStatus()).isEqualTo(429);
        assertThat(ClientePrueba.json(sexto).get("error").asString())
                .isEqualTo("Demasiados intentos. Intenta de nuevo en unos minutos.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM evento WHERE tipo = 'login.bloqueado' AND email = ?",
                Integer.class, c.email())).isEqualTo(1);
        // Ni siquiera la contrasena buena pasa mientras dura el bloqueo.
        reloj.avanzar(Duration.ofMinutes(14));
        assertThat(cliente().login(c.email(), c.password()).getResponse().getStatus()).isEqualTo(429);

        reloj.avanzar(Duration.ofMinutes(1));
        assertThat(cliente().login(c.email(), c.password()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void elBloqueoTambienAplicaACorreosInexistentesSinRevelarlo() throws Exception {
        String fantasma = ClientePrueba.emailUnico();
        for (int i = 0; i < 5; i++) {
            assertThat(cliente().login(fantasma, "Otra-Clave-9999").getResponse().getStatus()).isEqualTo(401);
        }
        assertThat(cliente().login(fantasma, "Otra-Clave-9999").getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void elTopeDe30PorIpBloqueaCorreosDistintos() throws Exception {
        ClientePrueba nav = cliente();
        for (int i = 0; i < 30; i++) {
            assertThat(nav.login(ClientePrueba.emailUnico(), "Otra-Clave-9999").getResponse().getStatus()).isEqualTo(401);
        }
        assertThat(nav.login(ClientePrueba.emailUnico(), "Otra-Clave-9999").getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void elExitoLimpiaElContadorDelCorreo() throws Exception {
        Cuenta c = nueva();
        for (int ronda = 0; ronda < 2; ronda++) {
            for (int i = 0; i < 4; i++) {
                assertThat(cliente().login(c.email(), "Otra-Clave-9999").getResponse().getStatus()).isEqualTo(401);
            }
            assertThat(cliente().login(c.email(), c.password()).getResponse().getStatus()).isEqualTo(200);
        }
    }

    @Test
    void conPeticionesSimultaneasNuncaPasanMasDeCinco() throws Exception {
        Cuenta c = nueva();
        int cantidad = 14;
        List<ClientePrueba> navegadores = new ArrayList<>();
        for (int i = 0; i < cantidad; i++) {
            ClientePrueba nav = cliente();
            nav.csrf();
            navegadores.add(nav);
        }
        ExecutorService pool = Executors.newFixedThreadPool(cantidad);
        CountDownLatch salida = new CountDownLatch(1);
        List<Future<Integer>> futuros = new ArrayList<>();
        for (ClientePrueba nav : navegadores) {
            futuros.add(pool.submit(() -> {
                salida.await();
                return nav.login(c.email(), "Otra-Clave-9999").getResponse().getStatus();
            }));
        }
        salida.countDown();
        int rechazadas = 0;
        int bloqueadas = 0;
        for (Future<Integer> f : futuros) {
            int estado = f.get();
            if (estado == 401) {
                rechazadas++;
            } else if (estado == 429) {
                bloqueadas++;
            }
        }
        pool.shutdownNow();
        assertThat(rechazadas).isEqualTo(5);
        assertThat(bloqueadas).isEqualTo(cantidad - 5);
    }

    @Test
    void unErrorCriptoConLaContrasenaCorrectaEs500GenericoYNoCuentaComoIntento() throws Exception {
        Cuenta c = nueva();
        long id = idDe(c.email());
        // Corrompe la DEK envuelta: la contrasena sigue siendo correcta para BCrypt, pero GCM falla.
        jdbc.update("UPDATE llave_usuario SET dek_password = decode(repeat('ab', 48), 'hex') WHERE usuario_id = ?", id);
        ClientePrueba nav = cliente();
        for (int i = 0; i < 7; i++) {
            MvcResult r = nav.login(c.email(), c.password());
            assertThat(r.getResponse().getStatus()).isEqualTo(500);
            assertThat(ClientePrueba.json(r).get("error").asString()).doesNotContain("incorrectos", "cripto");
        }
        assertThat(nav.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void elLoginCambiaElIdDeSesionYCierraLaAnterior() throws Exception {
        Cuenta c = nueva();
        ClientePrueba nav = cliente();
        String token = nav.csrf();
        MockHttpSession anonima = nav.sesion();
        String idAnonima = anonima.getId();

        MvcResult r = nav.login(c.email(), c.password());

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(nav.sesion()).isNotSameAs(anonima);
        assertThat(nav.sesion().getId()).isNotEqualTo(idAnonima);
        assertThat(anonima.isInvalid()).isTrue();
        // El token CSRF de la sesion vieja ya no vale en la nueva (queda rotado).
        assertThat(nav.postConToken("/api/auth/logout", Map.of(), token).getResponse().getStatus()).isEqualTo(403);
        // Y la sesion vieja no autentica a nadie.
        ClientePrueba intruso = cliente().conSesion(anonima);
        assertThat(intruso.get("/api/auth/yo").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void iniciarSesionConOtraCuentaNoMezclaDatosNiDejaVivaLaLlaveAnterior() throws Exception {
        Cuenta a = nueva();
        Cuenta b = nueva();
        ClientePrueba nav = cliente();
        nav.login(a.email(), a.password());
        MockHttpSession sesionA = nav.sesion();
        LlaveAbierta llaveA = (LlaveAbierta) sesionA.getAttribute(Autenticar.ATRIBUTO_LLAVE);
        assertThat(llaveA.estaAbierta()).isTrue();

        nav.login(b.email(), b.password());

        assertThat(sesionA.isInvalid()).isTrue();
        assertThat(llaveA.estaAbierta()).isFalse();
        assertThat(ClientePrueba.json(nav.get("/api/auth/yo")).get("email").asString()).isEqualTo(b.email());
    }

    @Test
    void laSesionGuardaLaLlaveElInstanteYSeRegistra() throws Exception {
        Cuenta c = nueva();
        ClientePrueba nav = cliente();
        nav.login(c.email(), c.password());
        MockHttpSession s = nav.sesion();

        assertThat(s.getAttribute(Autenticar.ATRIBUTO_LLAVE)).isInstanceOf(LlaveAbierta.class);
        assertThat(s.getAttribute(Autenticar.ATRIBUTO_CREADA)).isEqualTo(reloj.instant());
        // La sesion del alta (otro navegador) sigue viva: hay dos registradas.
        assertThat(sesionesActivas.cantidad(idDe(c.email()))).isEqualTo(2);
    }
}
