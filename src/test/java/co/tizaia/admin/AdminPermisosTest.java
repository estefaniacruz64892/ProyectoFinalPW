package co.tizaia.admin;

import static org.assertj.core.api.Assertions.assertThat;

import co.tizaia.soporte.ClientePrueba;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Matriz RBAC editable: validación, efecto inmediato, admin que no se bloquea, concurrencia. */
class AdminPermisosTest extends PruebaAdmin {

    private static final List<String> CATALOGO = List.of("cuenta.ver", "pago.realizar", "historial.ver",
            "consulta.crear", "admin.resumen", "admin.usuarios", "admin.permisos", "admin.planes", "admin.eventos");

    /** La matriz tal como la lee admin.js: los cuatro roles. */
    private Map<String, List<String>> matrizActual(Sesion admin) throws Exception {
        JsonNode matriz = cuerpo(admin.nav().get("/api/admin/permisos")).get("matriz");
        Map<String, List<String>> salida = new LinkedHashMap<>();
        matriz.properties().forEach(e -> salida.put(e.getKey(), new ArrayList<>(ClientePrueba.textos(e.getValue()))));
        return salida;
    }

    private MvcResult guardar(Sesion admin, Map<String, List<String>> matriz) throws Exception {
        return admin.nav().put("/api/admin/permisos", Map.of("matriz", matriz));
    }

    @Test
    void laLecturaTraeRolesCatalogoYMatrizEnOrden() throws Exception {
        Sesion admin = admin();
        JsonNode r = cuerpo(admin.nav().get("/api/admin/permisos"));

        assertThat(ClientePrueba.textos(r.get("roles"))).containsExactly("pendiente", "basico", "avanzado", "admin");
        assertThat(claves(r.get("permisos"))).containsExactlyElementsOf(CATALOGO);
        assertThat(r.get("permisos").get("consulta.crear").asString()).isEqualTo("Crear consultas");
        assertThat(ClientePrueba.textos(r.get("matriz").get("pendiente")))
                .containsExactly("cuenta.ver", "pago.realizar", "historial.ver");
        assertThat(ClientePrueba.textos(r.get("matriz").get("basico")))
                .containsExactly("cuenta.ver", "pago.realizar", "historial.ver", "consulta.crear");
        assertThat(ClientePrueba.textos(r.get("matriz").get("admin"))).containsExactlyElementsOf(CATALOGO);
    }

    @Test
    void quitarConsultaCrearABasicoSurteEfectoInmediatoEnLaSesionAbierta() throws Exception {
        Sesion admin = admin();
        Sesion basico = basico();
        assertThat(estado(basico.nav().post("/api/casos", Map.of("texto", "Primera consulta")))).isEqualTo(201);
        Map<String, List<String>> matriz = matrizActual(admin);
        matriz.get("basico").remove("consulta.crear");
        int eventos = eventos("permisos.cambiados", admin.id());

        assertThat(estado(guardar(admin, matriz))).isEqualTo(200);

        MvcResult r = basico.nav().post("/api/casos", Map.of("texto", "Segunda consulta"));
        assertThat(estado(r)).isEqualTo(403);
        assertThat(ClientePrueba.textos(cuerpo(r).get("permisos_faltantes"))).containsExactly("consulta.crear");
        assertThat(ClientePrueba.textos(cuerpo(basico.nav().get("/api/auth/yo")).get("permisos")))
                .doesNotContain("consulta.crear");
        assertThat(matrizActual(admin).get("basico")).doesNotContain("consulta.crear");
        // Un evento con el detalle de la baja, a nombre del admin y tras el commit.
        assertThat(eventos("permisos.cambiados", admin.id())).isEqualTo(eventos + 1);
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'permisos.cambiados' "
                + "AND usuario_id = ? ORDER BY id DESC LIMIT 1", String.class, admin.id()))
                .isEqualTo("altas=[] bajas=[basico:consulta.crear]");

        // Restaurar: vuelve a poder consultar sin reiniciar sesión.
        matriz.get("basico").add("consulta.crear");
        assertThat(estado(guardar(admin, matriz))).isEqualTo(200);
        assertThat(estado(basico.nav().post("/api/casos", Map.of("texto", "Tercera consulta")))).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT detalle FROM evento WHERE tipo = 'permisos.cambiados' "
                + "AND usuario_id = ? ORDER BY id DESC LIMIT 1", String.class, admin.id()))
                .isEqualTo("altas=[basico:consulta.crear] bajas=[]");
    }

    @Test
    void sinCambiosNoHayEvento() throws Exception {
        Sesion admin = admin();
        int eventos = eventos("permisos.cambiados", admin.id());
        assertThat(estado(guardar(admin, matrizActual(admin)))).isEqualTo(200);
        assertThat(eventos("permisos.cambiados", admin.id())).isEqualTo(eventos);
        assertThat(matrizEnBase()).hasSize(20);
    }

    @Test
    void losRolesAusentesNoSeModifican() throws Exception {
        Sesion admin = admin();
        var antes = matrizEnBase();
        assertThat(estado(guardar(admin, Map.of("pendiente", List.of("cuenta.ver", "historial.ver"))))).isEqualTo(200);
        Map<String, List<String>> ahora = matrizActual(admin);
        assertThat(ahora.get("pendiente")).containsExactly("cuenta.ver", "historial.ver");
        assertThat(ahora.get("basico")).containsExactly("cuenta.ver", "pago.realizar", "historial.ver", "consulta.crear");
        assertThat(ahora.get("avanzado")).hasSize(4);
        assertThat(ahora.get("admin")).hasSize(9);
        assertThat(matrizEnBase()).hasSize(antes.size() - 1);
    }

    @Test
    void lasMatricesInvalidasDan400SinCambiosParciales() throws Exception {
        Sesion admin = admin();
        var antes = matrizEnBase();
        List<Object> invalidas = List.of(
                // admin.* fuera del rol admin
                Map.of("matriz", Map.of("basico", List.of("cuenta.ver", "admin.resumen"))),
                Map.of("matriz", Map.of("pendiente", List.of("admin.eventos"))),
                // válido el primero, inválido el segundo: nada se aplica
                Map.of("matriz", Map.of("pendiente", List.of("cuenta.ver"), "avanzado", List.of("permiso.inventado"))),
                Map.of("matriz", Map.of("rol_inventado", List.of("cuenta.ver"))),
                Map.of("matriz", Map.of("basico", List.of("permiso.inventado"))),
                Map.of("matriz", Map.of("basico", List.of("cuenta.ver", "cuenta.ver"))),
                Map.of("matriz", Map.of("basico", "cuenta.ver")),
                Map.of("matriz", Map.of("basico", List.of(1))),
                Map.of("matriz", List.of()),
                Map.of("matriz", "x"),
                Map.of(),
                Map.of("otra", Map.of()),
                "{\"matriz\":null}",
                "[]",
                "{");
        for (Object cuerpo : invalidas) {
            MvcResult r = admin.nav().put("/api/admin/permisos", cuerpo);
            assertThat(estado(r)).as(String.valueOf(cuerpo)).isEqualTo(400);
            assertThat(cuerpo(r).get("error").asString()).isNotBlank();
            assertThat(matrizEnBase()).as(String.valueOf(cuerpo)).isEqualTo(antes);
        }
        assertThat(eventos("permisos.cambiados", admin.id())).isZero();
    }

    @Test
    void elAdminConservaAdminYCuentaVerAunqueNoVengan() throws Exception {
        Sesion admin = admin();
        // Sin ningún permiso de administración y sin cuenta.ver: se agregan de nuevo.
        assertThat(estado(guardar(admin, Map.of("admin", List.of("historial.ver"))))).isEqualTo(200);

        Map<String, List<String>> ahora = matrizActual(admin);
        assertThat(ahora.get("admin")).containsExactly("cuenta.ver", "historial.ver", "admin.resumen",
                "admin.usuarios", "admin.permisos", "admin.planes", "admin.eventos");
        // El admin sigue entrando a su propia configuración.
        assertThat(estado(admin.nav().get("/api/admin/permisos"))).isEqualTo(200);
        assertThat(estado(admin.nav().get("/api/auth/yo"))).isEqualTo(200);

        // Lo mismo si manda exactamente lo que admin.js manda, sin cuenta.ver ni un admin.*.
        Map<String, List<String>> recortada = matrizActual(admin);
        recortada.get("admin").remove("cuenta.ver");
        recortada.get("admin").remove("admin.permisos");
        assertThat(estado(guardar(admin, recortada))).isEqualTo(200);
        assertThat(matrizActual(admin).get("admin")).contains("cuenta.ver", "admin.permisos");
    }

    @Test
    void dosPutSimultaneosDejanUnaMatrizCompletaDeUnoDeLosDos() throws Exception {
        Sesion admin1 = admin();
        Sesion admin2 = admin();
        // A quita consulta.crear a basico y se la deja a avanzado; B hace lo contrario. Mezclados
        // (ambos sin ella o ambos con ella) solo salen si los PUT se pisan.
        Map<String, List<String>> a = Map.of("basico", List.of("cuenta.ver", "pago.realizar", "historial.ver"),
                "avanzado", List.of("cuenta.ver", "pago.realizar", "historial.ver", "consulta.crear"));
        Map<String, List<String>> b = Map.of("basico", List.of("cuenta.ver", "pago.realizar", "historial.ver", "consulta.crear"),
                "avanzado", List.of("cuenta.ver", "pago.realizar", "historial.ver"));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 8; i++) {
                restaurarMatriz();
                CountDownLatch salida = new CountDownLatch(1);
                Future<Integer> fa = pool.submit(() -> {
                    salida.await();
                    return estado(guardar(admin1, a));
                });
                Future<Integer> fb = pool.submit(() -> {
                    salida.await();
                    return estado(guardar(admin2, b));
                });
                salida.countDown();
                assertThat(fa.get()).isEqualTo(200);
                assertThat(fb.get()).isEqualTo(200);

                boolean basicoTiene = tiene("basico", "consulta.crear");
                boolean avanzadoTiene = tiene("avanzado", "consulta.crear");
                assertThat(basicoTiene).as("exactamente uno de los dos conserva consulta.crear (vuelta %d)", i)
                        .isNotEqualTo(avanzadoTiene);
                assertThat(matrizEnBase().size()).isEqualTo(19);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private boolean tiene(String rol, String permiso) {
        return jdbc.queryForObject("SELECT count(*) FROM rol_permiso WHERE rol = ? AND permiso = ?",
                Integer.class, rol, permiso) > 0;
    }
}
