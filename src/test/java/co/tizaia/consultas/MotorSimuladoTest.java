package co.tizaia.consultas;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Motor simulado: formato, temas, uso del contexto, neutralización de markdown y variación (sin Spring). */
class MotorSimuladoTest {

    private static final MotorSimulado CERO = new MotorSimulado(limite -> 0);
    private static final MotorSimulado ULTIMO = new MotorSimulado(limite -> limite - 1);

    private static Turno usuario(String texto) {
        return new Turno("user", texto);
    }

    private static Turno modelo(String texto) {
        return new Turno("model", texto);
    }

    @Test
    void tieneElFormatoPedidoYTerminaConElAvisoDeSimulacion() {
        String r = CERO.responder(List.of(), "Necesito orientación sobre un tema");
        assertThat(r).startsWith("## Respuesta directa");
        assertThat(r.indexOf("## Respuesta directa")).isLessThan(r.indexOf("## Recomendaciones"));
        assertThat(r.lines().filter(l -> l.startsWith("- ")).count()).isGreaterThanOrEqualTo(3);
        String ultima = r.lines().reduce((a, b) -> b).orElseThrow();
        assertThat(ultima).startsWith("Aviso:").contains("respuesta simulada de demostración");
    }

    @Test
    void nuncaQuedaVacia() {
        assertThat(CERO.responder(List.of(), "")).isNotBlank();
        assertThat(CERO.responder(null, null)).isNotBlank();
        assertThat(CERO.responder(List.of(), "   ")).contains("## Recomendaciones");
    }

    @Test
    void detectaCadaTemaPorPalabrasClave() {
        assertThat(MotorSimulado.detectarTema("Un acoso entre estudiantes y un conflicto en el patio", List.of()))
                .isEqualTo(MotorSimulado.Tema.CONVIVENCIA);
        assertThat(MotorSimulado.detectarTema("Debido proceso en un caso DISCIPLINARIO con descargos", List.of()))
                .isEqualTo(MotorSimulado.Tema.DISCIPLINARIO);
        assertThat(MotorSimulado.detectarTema("Publicar imágenes de menores y sus datos personales", List.of()))
                .isEqualTo(MotorSimulado.Tema.MENORES);
        assertThat(MotorSimulado.detectarTema("Redactar una resolución y un acta del consejo directivo", List.of()))
                .isEqualTo(MotorSimulado.Tema.DOCUMENTOS);
        assertThat(MotorSimulado.detectarTema("Un docente con contrato y licencia", List.of()))
                .isEqualTo(MotorSimulado.Tema.LABORAL);
        assertThat(MotorSimulado.detectarTema("Hola, ¿qué tal?", List.of())).isEqualTo(MotorSimulado.Tema.GENERAL);
    }

    @Test
    void ignoraTildesYMayusculasAlDetectar() {
        assertThat(MotorSimulado.detectarTema("SANCIÓN Y SUSPENSIÓN", List.of()))
                .isEqualTo(MotorSimulado.Tema.DISCIPLINARIO);
    }

    @Test
    void sinPistasEnLaPreguntaUsaElContexto() {
        List<Turno> contexto = List.of(usuario("Tenemos un caso de matoneo"), modelo("respuesta"));
        assertThat(MotorSimulado.detectarTema("¿Y ahora qué hacemos?", contexto))
                .isEqualTo(MotorSimulado.Tema.CONVIVENCIA);
    }

    @Test
    void lasRecomendacionesCambianSegunElTema() {
        String convivencia = CERO.responder(List.of(), "Hay acoso escolar");
        String menores = CERO.responder(List.of(), "Fotos de menores");
        assertThat(convivencia).isNotEqualTo(menores);
        assertThat(convivencia).contains("ruta de atención de convivencia");
        assertThat(menores).contains("autorización de los padres");
    }

    @Test
    void usaDeVerdadElContextoCitaLaPrimeraYLaAnteriorYCuentaIntercambios() {
        List<Turno> contexto = List.of(
                usuario("Pregunta inicial sobre convivencia"), modelo("r1"),
                usuario("Segunda pregunta"), modelo("r2"),
                usuario("Tercera pregunta, la anterior"), modelo("r3"));
        String r = CERO.responder(contexto, "Cuarta pregunta");
        assertThat(r).contains("«Pregunta inicial sobre convivencia»")
                .contains("«Tercera pregunta, la anterior»")
                .doesNotContain("Segunda pregunta")
                .contains("llevamos 4 intercambios");
    }

    @Test
    void sinContextoLoDiceYConUnaSolaPreguntaPreviaNoLaDuplica() {
        assertThat(CERO.responder(List.of(), "hola")).contains("primera pregunta de este caso");
        String r = CERO.responder(List.of(usuario("Solo una"), modelo("r")), "otra");
        assertThat(r).contains("«Solo una»").contains("llevamos 2 intercambios").doesNotContain(" y la anterior ");
    }

    @Test
    void losFragmentosSeRecortanSeAplanaYSeNeutralizaElMarkdown() {
        String largo = "# Titulo **fuerte** _cursiva_ `codigo`\nsegunda línea\t" + "x".repeat(300);
        List<Turno> contexto = List.of(usuario(largo), modelo("r"));
        String r = CERO.responder(contexto, "otra");
        String cita = r.substring(r.indexOf('«') + 1, r.indexOf('»'));
        assertThat(cita).hasSizeLessThanOrEqualTo(MotorSimulado.MAX_FRAGMENTO + 1).endsWith("…")
                .doesNotContain("\n", "#", "*", "_", "`", "\t");
        assertThat(cita).startsWith("Titulo fuerte cursiva codigo segunda línea");
        // Una cita jamás agrega encabezados: solo hay los dos del formato.
        assertThat(r.lines().filter(l -> l.startsWith("#")).count()).isEqualTo(2);
    }

    @Test
    void elRecorteNoPartePares() {
        // Con un prefijo de una letra, la posición 120 cae en medio de un par sustituto.
        String f = MotorSimulado.fragmento("a" + "😀".repeat(100));
        assertThat(f).endsWith("…");
        String sinPuntos = f.substring(0, f.length() - 1);
        assertThat(Entradas.esTextoSeguro(sinPuntos)).isTrue();
        assertThat(sinPuntos).hasSizeLessThanOrEqualTo(MotorSimulado.MAX_FRAGMENTO);
        assertThat(sinPuntos.codePoints().skip(1).allMatch(cp -> cp == 0x1F600)).isTrue();
        assertThat(MotorSimulado.fragmento(" # * ")).isEqualTo("(sin texto)");
    }

    @Test
    void laRedaccionVariaConElSelector() {
        String a = CERO.responder(List.of(), "Un asunto de convivencia");
        String b = ULTIMO.responder(List.of(), "Un asunto de convivencia");
        assertThat(a).isNotEqualTo(b);
        Set<String> distintas = new HashSet<>();
        Random azar = new Random(7);
        MotorSimulado aleatorio = new MotorSimulado(azar::nextInt);
        for (int i = 0; i < 12; i++) {
            distintas.add(aleatorio.responder(List.of(), "Un asunto de convivencia"));
        }
        assertThat(distintas.size()).isGreaterThan(3);
    }

    @Test
    void elMismoSelectorDaElMismoTexto() {
        assertThat(CERO.responder(List.of(), "igual")).isEqualTo(CERO.responder(List.of(), "igual"));
    }

    @Test
    void noCitaArticulosNiNormas() {
        for (String pregunta : List.of("acoso", "menores", "sanción", "resolución", "docente", "hola")) {
            for (MotorSimulado motor : List.of(CERO, ULTIMO)) {
                String r = motor.responder(List.of(), pregunta).toLowerCase();
                assertThat(r).doesNotContain("artículo", "articulo", "decreto", "sentencia", "ley ", "ley 1");
                assertThat(r).doesNotContainPattern("\\d{3,}");
            }
        }
    }

    @Test
    void elTurnoNoMuestraSuContenido() {
        Turno turno = usuario("texto-confidencial");
        assertThat(turno.toString()).doesNotContain("confidencial").contains("user");
        assertThat(turno.texto()).isEqualTo("texto-confidencial");
    }
}
