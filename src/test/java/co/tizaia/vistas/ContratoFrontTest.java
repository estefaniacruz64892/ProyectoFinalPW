package co.tizaia.vistas;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Contrato entre el front copiado y las plantillas: cada id que un JS pide con
 * {@code $("...")} o {@code getElementById("...")} debe existir en las paginas
 * renderizadas que cargan ese JS.
 */
class ContratoFrontTest extends PruebaVistas {

    private static final Pattern ID_EN_JS =
            Pattern.compile("(?:\\$|getElementById)\\(\"([^\"]+)\"\\)");

    /** JS -> paginas que lo cargan (se comprueba contra la union de sus ids). */
    private static final Map<String, List<String>> PAGINAS_POR_JS = Map.of(
            "acceso.js", List.of("/login", "/registro", "/recuperar", "/recuperar/nueva", "/verificar"),
            "admin.js", List.of("/admin"),
            "app.js", List.of("/app"),
            "configuracion.js", List.of("/configuracion"),
            "historial.js", List.of("/historial"),
            "lateral.js", List.of("/app", "/historial", "/configuracion"),
            "planes.js", List.of("/planes"),
            "publico.js", List.of("/", "/terminos"),
            "resultado.js", List.of("/pagos/resultado"));

    /** Ids que el JS crea o usa dinamicamente y no existen en las plantillas. */
    private static final Map<String, Set<String>> EXCEPCIONES = Map.of();

    private static final List<String> TODAS_LAS_PAGINAS = List.of("/", "/login", "/registro", "/recuperar",
            "/recuperar/nueva", "/verificar", "/planes", "/terminos", "/privacidad", "/app", "/historial", "/configuracion", "/admin",
            "/pagos/resultado");

    private static final List<String> JS_SIN_CAMBIOS = List.of(
            "admin.js", "app.js", "historial.js", "lateral.js", "planes.js", "publico.js", "resultado.js");
    private static final List<String> JS_CON_CAMBIOS = List.of("comun.js", "acceso.js", "configuracion.js");
    private static final List<String> IMAGENES = List.of(
            "favicon.png", "icono-t.png", "icono.png", "logo-marca.png", "logo-t.png", "logo.png", "pizarra.jpg");

    @Test
    void cadaIdDeLosJsExisteEnSusPlantillas() throws Exception {
        for (Map.Entry<String, List<String>> e : PAGINAS_POR_JS.entrySet()) {
            Set<String> idsDePlantillas = new LinkedHashSet<>();
            for (String url : e.getValue()) {
                String html = paginaRenderizada(url);
                assertThat(html).as(url + " carga " + e.getKey()).contains("/js/" + e.getKey() + "?v=10");
                idsDePlantillas.addAll(idsEnHtml(html));
            }
            Set<String> faltan = new LinkedHashSet<>(idsEnJs(e.getKey()));
            faltan.removeAll(idsDePlantillas);
            faltan.removeAll(EXCEPCIONES.getOrDefault(e.getKey(), Set.of()));
            assertThat(faltan).as("ids de " + e.getKey() + " ausentes en " + e.getValue()).isEmpty();
        }
    }

    @Test
    void comunJsSoloPideIdsPresentesEnTodasLasPaginas() throws Exception {
        Set<String> ids = idsEnJs("comun.js");
        assertThat(ids).contains("avisos");
        for (String url : TODAS_LAS_PAGINAS) {
            Set<String> faltan = new LinkedHashSet<>(ids);
            faltan.removeAll(idsEnHtml(paginaRenderizada(url)));
            faltan.removeAll(EXCEPCIONES.getOrDefault("comun.js", Set.of()));
            assertThat(faltan).as("ids de comun.js ausentes en " + url).isEmpty();
        }
    }

    @Test
    void cadaPaginaCargaComunJsYSusEstaticosExisten() throws Exception {
        for (String url : TODAS_LAS_PAGINAS) {
            String html = paginaRenderizada(url);
            assertThat(html).as(url).contains("/js/comun.js?v=10", "/css/tiza.css?v=10", "id=\"avisos\"");
            Matcher m = Pattern.compile("(?:src|href)=\"(/(?:js|css|img)/[^\"?]+)").matcher(html);
            while (m.find()) {
                assertThat(new ClassPathResource("static" + m.group(1)).exists()).as(m.group(1)).isTrue();
            }
        }
    }

    @Test
    void losEstaticosCopiadosExisten() throws IOException {
        List<String> rutas = new ArrayList<>(List.of("css/tiza.css"));
        IMAGENES.forEach(i -> rutas.add("img/" + i));
        JS_SIN_CAMBIOS.forEach(j -> rutas.add("js/" + j));
        JS_CON_CAMBIOS.forEach(j -> rutas.add("js/" + j));
        for (String ruta : rutas) {
            ClassPathResource recurso = new ClassPathResource("static/" + ruta);
            assertThat(recurso.exists()).as(ruta).isTrue();
            try (InputStream in = recurso.getInputStream()) {
                assertThat(in.readAllBytes()).as(ruta + " no vacio").isNotEmpty();
            }
        }
    }

    @Test
    void lasPlantillasNoUsanUtextNiMigranLoExcluido() throws IOException {
        Path raiz = Paths.get("src/main/resources/templates");
        try (Stream<Path> archivos = Files.walk(raiz)) {
            for (Path p : archivos.filter(f -> f.toString().endsWith(".html")).toList()) {
                String contenido = Files.readString(p, StandardCharsets.UTF_8);
                assertThat(contenido).as(p.toString()).doesNotContain("th:utext", "[(");
            }
        }
        for (String excluida : List.of("perfil", "redirigir", "restablecer", "simulador_pago", "_logo", "_marca", "_legal")) {
            assertThat(Files.exists(raiz.resolve(excluida + ".html"))).as(excluida).isFalse();
        }
    }

    @Test
    void elJsDeAccesoYaNoTieneAuth0NiRestablecer() throws IOException {
        String acceso = lecturaJs("acceso.js");
        assertThat(acceso).doesNotContain("form-restablecer", "form-perfil", "recordar", "correo-enviado");
        assertThat(acceso).contains("pagehide", "aria-disabled", "codigo_recuperacion");
        assertThat(lecturaJs("comun.js")).contains("csrf-header", "csrf-token");
    }

    // ------------------------------------------------------------ apoyo

    private static Set<String> idsEnJs(String archivo) throws IOException {
        Set<String> ids = new LinkedHashSet<>();
        Matcher m = ID_EN_JS.matcher(lecturaJs(archivo));
        while (m.find()) {
            ids.add(m.group(1));
        }
        return ids;
    }

    private static Set<String> idsEnHtml(String html) {
        Set<String> ids = new LinkedHashSet<>();
        Matcher m = Pattern.compile("\\sid=\"([^\"]+)\"").matcher(html);
        while (m.find()) {
            ids.add(m.group(1));
        }
        return ids;
    }

    private static String lecturaJs(String archivo) throws IOException {
        try (InputStream in = new ClassPathResource("static/js/" + archivo).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
