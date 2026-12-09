package co.tizaia.consultas;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntUnaryOperator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Motor de demostración: no usa red ni modelos. Detecta el tema escolar por palabras clave y
 * arma una respuesta con recomendaciones prácticas GENÉRICAS (nunca cita artículos ni inventa
 * normas). Usa el contexto del caso (pregunta inicial, pregunta anterior y número de
 * intercambios) y varía su redacción con un selector aleatorio inyectable, de modo que
 * regenerar produzca un texto distinto.
 */
@Component
public class MotorSimulado implements MotorRespuesta {

    static final int MAX_FRAGMENTO = 120;
    static final String ENCABEZADO_DIRECTA = "## Respuesta directa";
    static final String ENCABEZADO_RECOMENDACIONES = "## Recomendaciones";
    static final String AVISO = "Aviso: esta es una respuesta simulada de demostración; no proviene de un "
            + "modelo de IA real ni reemplaza la asesoría de un profesional del derecho.";

    /** Temas en orden de prioridad (desempata el primero). */
    enum Tema { MENORES, DISCIPLINARIO, CONVIVENCIA, DOCUMENTOS, LABORAL, GENERAL }

    private static final List<String> APERTURAS_GENERAL = List.of(
            "Para orientarte con tu consulta, lo más útil es ordenar los hechos y actuar de forma documentada.",
            "Tu consulta se resuelve mejor si separas los hechos, las personas involucradas y la decisión que debes tomar.",
            "Antes de decidir, conviene tener claro qué ocurrió, quién participó y qué procedimiento interno aplica.");

    private static final List<String> APERTURAS_MENORES = List.of(
            "Cuando hay datos o imágenes de menores de edad de por medio, la prioridad es protegerlos y limitar quién accede a ellos.",
            "El manejo de información e imágenes de estudiantes menores exige cautela: solo debe tratarse lo estrictamente necesario.",
            "En asuntos que involucran datos de menores, lo prudente es restringir el acceso y documentar para qué se usan.");

    private static final List<String> APERTURAS_DISCIPLINARIO = List.of(
            "En un proceso disciplinario escolar lo central es garantizar el debido proceso a todas las partes.",
            "Antes de sancionar, la institución debe asegurarse de seguir su procedimiento y de escuchar al estudiante y a su familia.",
            "Una decisión disciplinaria sólida se apoya en hechos probados, en la oportunidad de defenderse y en la proporcionalidad.");

    private static final List<String> APERTURAS_CONVIVENCIA = List.of(
            "Las situaciones de convivencia se manejan mejor combinando atención oportuna, registro y seguimiento.",
            "Ante un conflicto de convivencia, lo recomendable es actuar rápido, proteger a los afectados y dejar constancia.",
            "Para un caso de convivencia escolar conviene activar la ruta de atención de la institución y hacerle seguimiento.");

    private static final List<String> APERTURAS_DOCUMENTOS = List.of(
            "Los documentos institucionales deben ser coherentes entre sí y contar con soportes de su aprobación.",
            "Para elaborar o ajustar un documento institucional, revisa primero qué instancia lo aprueba y cómo se comunica.",
            "Un documento institucional bien construido es claro, está motivado y se socializa con la comunidad educativa.");

    private static final List<String> APERTURAS_LABORAL = List.of(
            "En asuntos laborales de docentes, lo clave es actuar con base en el contrato, los soportes y los trámites internos.",
            "Una situación laboral docente se aborda revisando el tipo de vinculación, los hechos y los registros disponibles.",
            "Antes de tomar una decisión laboral, reúne los soportes y verifica el procedimiento aplicable a la vinculación del docente.");

    private static final List<String> RECOMENDACIONES_GENERAL = List.of(
            "Escribe una cronología breve con fechas, personas y hechos, evitando juicios de valor.",
            "Reúne y conserva los soportes (actas, comunicaciones, registros) en un expediente ordenado.",
            "Revisa el manual de convivencia y los reglamentos internos vigentes de tu institución.",
            "Comunica por escrito las decisiones importantes y guarda constancia de su recibido.",
            "Si la situación es compleja, consulta con un abogado o con la autoridad educativa competente.",
            "Define quién es responsable de cada paso y en qué plazos se hará seguimiento.");

    private static final List<String> RECOMENDACIONES_MENORES = List.of(
            "Recoge solo los datos e imágenes estrictamente necesarios y define para qué se usarán.",
            "Verifica que exista autorización de los padres o acudientes antes de usar o compartir imágenes de menores.",
            "Restringe el acceso a esa información a las personas que realmente la necesitan y guárdala de forma segura.",
            "Evita enviar datos de estudiantes por canales informales o grupos de mensajería abiertos.",
            "Define por cuánto tiempo se conservará la información y cómo se eliminará después.",
            "Ante una posible vulneración de los derechos de un menor, activa la ruta de protección de tu institución.");

    private static final List<String> RECOMENDACIONES_DISCIPLINARIO = List.of(
            "Informa por escrito al estudiante y a su acudiente los hechos que se le atribuyen.",
            "Permite que presenten sus descargos y aporten pruebas antes de decidir.",
            "Verifica que la falta y la sanción estén previstas en el manual de convivencia vigente.",
            "Procura que la medida sea proporcional y tenga un enfoque formativo.",
            "Deja constancia escrita de cada actuación y notifica la decisión indicando los recursos disponibles.",
            "Revisa que quien decide tenga la competencia para hacerlo según el procedimiento interno.");

    private static final List<String> RECOMENDACIONES_CONVIVENCIA = List.of(
            "Atiende primero a las personas afectadas y activa la ruta de atención de convivencia de la institución.",
            "Registra los hechos de manera objetiva y reserva la identidad de los menores involucrados.",
            "Cita a los acudientes y deja constancia de los compromisos que se acuerden.",
            "Prioriza las estrategias de mediación y restauración antes que las medidas puramente punitivas.",
            "Haz seguimiento periódico al caso e informa a las instancias que correspondan.",
            "Si hay riesgo para la integridad de algún estudiante, remite a las entidades de protección.");

    private static final List<String> RECOMENDACIONES_DOCUMENTOS = List.of(
            "Revisa qué instancia (consejo directivo, rectoría u otra) debe aprobar el documento.",
            "Mantén coherencia con el proyecto educativo y con los demás reglamentos de la institución.",
            "Motiva la decisión: indica los hechos, el fundamento y lo que se resuelve, de forma clara.",
            "Socializa el documento con la comunidad educativa y conserva evidencia de la publicación.",
            "Numera, fecha y archiva cada versión para poder rastrear los cambios.",
            "Pide a un asesor jurídico que lo revise antes de firmarlo si tiene efectos importantes.");

    private static final List<String> RECOMENDACIONES_LABORAL = List.of(
            "Identifica el tipo de vinculación del docente y revisa las condiciones pactadas.",
            "Reúne los soportes del caso: contrato, comunicaciones, evaluaciones y registros de asistencia.",
            "Sigue el procedimiento interno y garantiza que el docente pueda ser escuchado antes de decidir.",
            "Evita decisiones apresuradas: documenta cada paso y consulta con el área de talento humano.",
            "Notifica por escrito y conserva constancia de recibido.",
            "Si hay riesgo de conflicto, consulta con un abogado laboral o con la entidad territorial.");

    private final IntUnaryOperator elegir;

    @Autowired
    public MotorSimulado() {
        this(limite -> ThreadLocalRandom.current().nextInt(limite));
    }

    /** {@code elegir.applyAsInt(n)} debe devolver un entero en {@code [0, n)}. */
    public MotorSimulado(IntUnaryOperator elegir) {
        this.elegir = elegir;
    }

    @Override
    public String responder(List<Turno> contexto, String pregunta) {
        List<Turno> previos = contexto == null ? List.of() : contexto;
        String actual = pregunta == null ? "" : pregunta;
        Tema tema = detectarTema(actual, previos);

        StringBuilder salida = new StringBuilder(900);
        salida.append(ENCABEZADO_DIRECTA).append("\n\n");
        salida.append(escoger(aperturas(tema))).append('\n');
        String continuidad = continuidad(previos);
        if (!continuidad.isEmpty()) {
            salida.append('\n').append(continuidad).append('\n');
        }
        salida.append("\n").append(ENCABEZADO_RECOMENDACIONES).append("\n\n");
        for (String recomendacion : escogerVarias(recomendaciones(tema), 4)) {
            salida.append("- ").append(recomendacion).append('\n');
        }
        salida.append('\n').append(AVISO);
        return salida.toString();
    }

    // ------------------------------------------------------------ contexto

    private String continuidad(List<Turno> previos) {
        List<Turno> delUsuario = previos.stream().filter(Turno::esDelUsuario).toList();
        if (delUsuario.isEmpty()) {
            return "Esta es la primera pregunta de este caso.";
        }
        String inicial = fragmento(delUsuario.get(0).texto());
        String anterior = fragmento(delUsuario.get(delUsuario.size() - 1).texto());
        int intercambios = delUsuario.size() + 1;
        StringBuilder sb = new StringBuilder();
        sb.append("Retomo el hilo de este caso: tu pregunta inicial fue «").append(inicial).append('»');
        if (delUsuario.size() > 1) {
            sb.append(" y la anterior «").append(anterior).append('»');
        }
        sb.append(". Con esta, llevamos ").append(intercambios).append(" intercambios en el contexto reciente.");
        return sb.toString();
    }

    /** Una línea, sin marcas de markdown y de unos 120 caracteres como máximo. */
    static String fragmento(String texto) {
        String limpio = texto.replaceAll("[#*_`]", " ").replaceAll("[\\s\\p{Z}]+", " ").trim();
        if (limpio.isEmpty()) {
            return "(sin texto)";
        }
        if (limpio.length() <= MAX_FRAGMENTO) {
            return limpio;
        }
        int fin = MAX_FRAGMENTO;
        if (Character.isHighSurrogate(limpio.charAt(fin - 1)) && Character.isLowSurrogate(limpio.charAt(fin))) {
            fin--;
        }
        return limpio.substring(0, fin).trim() + "…";
    }

    // ------------------------------------------------------------ temas

    static Tema detectarTema(String pregunta, List<Turno> previos) {
        Tema tema = detectar(pregunta);
        if (tema != Tema.GENERAL) {
            return tema;
        }
        // Sin pistas en la pregunta actual: se usa la última del usuario en el contexto que las tenga.
        for (int i = previos.size() - 1; i >= 0; i--) {
            if (previos.get(i).esDelUsuario()) {
                Tema previo = detectar(previos.get(i).texto());
                if (previo != Tema.GENERAL) {
                    return previo;
                }
            }
        }
        return Tema.GENERAL;
    }

    private static Tema detectar(String texto) {
        String t = Normalizer.normalize(texto.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        int mejor = 0;
        Tema elegido = Tema.GENERAL;
        for (Tema tema : Tema.values()) {
            int puntos = 0;
            for (String clave : claves(tema)) {
                if (t.contains(clave)) {
                    puntos++;
                }
            }
            if (puntos > mejor) {
                mejor = puntos;
                elegido = tema;
            }
        }
        return elegido;
    }

    private static List<String> claves(Tema tema) {
        return switch (tema) {
            case MENORES -> List.of("menor", "imagen", "foto", "video", "datos personales", "habeas",
                    "privacidad", "tratamiento de datos", "dato sensible", "grabacion");
            case DISCIPLINARIO -> List.of("disciplinar", "debido proceso", "sancion", "suspension", "descargos",
                    "expulsion", "cancelacion de matricula", "falta grave", "falta leve", "falta tipo");
            case CONVIVENCIA -> List.of("convivencia", "acoso", "matoneo", "bullying", "conflicto", "agresion",
                    "pelea", "ciberacoso", "mediacion", "maltrato");
            case DOCUMENTOS -> List.of("resolucion", "actas", "acta de", "manual", "circular", "reglamento", "documento",
                    "proyecto educativo", "consejo directivo", "comunicado");
            case LABORAL -> List.of("docente", "laboral", "contrato", "despido", "licencia", "nomina",
                    "profesor", "maestro", "planta", "incapacidad");
            case GENERAL -> List.of();
        };
    }

    private static List<String> aperturas(Tema tema) {
        return switch (tema) {
            case MENORES -> APERTURAS_MENORES;
            case DISCIPLINARIO -> APERTURAS_DISCIPLINARIO;
            case CONVIVENCIA -> APERTURAS_CONVIVENCIA;
            case DOCUMENTOS -> APERTURAS_DOCUMENTOS;
            case LABORAL -> APERTURAS_LABORAL;
            case GENERAL -> APERTURAS_GENERAL;
        };
    }

    private static List<String> recomendaciones(Tema tema) {
        return switch (tema) {
            case MENORES -> RECOMENDACIONES_MENORES;
            case DISCIPLINARIO -> RECOMENDACIONES_DISCIPLINARIO;
            case CONVIVENCIA -> RECOMENDACIONES_CONVIVENCIA;
            case DOCUMENTOS -> RECOMENDACIONES_DOCUMENTOS;
            case LABORAL -> RECOMENDACIONES_LABORAL;
            case GENERAL -> RECOMENDACIONES_GENERAL;
        };
    }

    // ------------------------------------------------------------ selección

    private String escoger(List<String> opciones) {
        return opciones.get(Math.floorMod(elegir.applyAsInt(opciones.size()), opciones.size()));
    }

    /** {@code cuantas} opciones distintas, en un orden que depende del selector. */
    private List<String> escogerVarias(List<String> opciones, int cuantas) {
        List<String> pendientes = new ArrayList<>(opciones);
        List<String> elegidas = new ArrayList<>();
        while (elegidas.size() < cuantas && !pendientes.isEmpty()) {
            elegidas.add(pendientes.remove(Math.floorMod(elegir.applyAsInt(pendientes.size()), pendientes.size())));
        }
        return elegidas;
    }
}
