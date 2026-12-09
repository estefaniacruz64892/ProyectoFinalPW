package co.tizaia.consultas;

import co.tizaia.config.ErrorNegocio;
import co.tizaia.cripto.Aad;
import co.tizaia.cripto.Cifrado;
import co.tizaia.cripto.ErrorCripto;
import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioCripto;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reglas de las consultas: crear, listar, abrir, renombrar, eliminar, enviar, regenerar y valorar.
 *
 * <ul>
 *   <li>Todo acceso lleva el usuario: un caso ajeno es indistinguible de uno inexistente (404).</li>
 *   <li>Las escrituras sobre un caso lo bloquean ({@code PESSIMISTIC_WRITE}) ANTES de leer su
 *       historial y de tomar ids de secuencia, de modo que dos envíos simultáneos quedan en
 *       orden: pregunta, respuesta, pregunta, respuesta.</li>
 *   <li>Títulos y mensajes se cifran con la DEK de la sesión; los ids se toman de las secuencias
 *       ANTES de cifrar porque el AAD los incluye.</li>
 *   <li>Si el motor falla o devuelve vacío, la transacción se deshace entera (502).</li>
 * </ul>
 */
@Service
public class ServicioConsultas {

    /** Mensajes previos del caso que se entregan al motor como contexto. */
    public static final int MAX_CONTEXTO = 20;

    static final String MENSAJE_NO_EXISTE = "Esa consulta no existe.";
    static final String MENSAJE_MOTOR = "No se pudo generar la respuesta. Intenta de nuevo.";
    static final String MENSAJE_MOTOR_OCUPADO = "El servicio de IA está ocupado. Intenta de nuevo en un momento.";
    static final String MENSAJE_SOLO_RESPUESTAS = "Solo se valoran respuestas.";
    static final String MENSAJE_NO_REGENERABLE = "Solo se puede regenerar la última respuesta del modelo.";
    static final String MENSAJE_SIN_SESION = "Debes iniciar sesión para continuar.";

    private static final Logger log = LoggerFactory.getLogger(ServicioConsultas.class);

    private final RepositorioCasos casos;
    private final RepositorioMensajes mensajes;
    private final ServicioCripto cripto;
    private final MotorRespuesta motor;
    private final Clock reloj;

    public ServicioConsultas(RepositorioCasos casos, RepositorioMensajes mensajes, ServicioCripto cripto,
                             MotorRespuesta motor, Clock reloj) {
        this.casos = casos;
        this.mensajes = mensajes;
        this.cripto = cripto;
        this.motor = motor;
        this.reloj = reloj;
    }

    // ------------------------------------------------------------ lectura

    @Transactional(readOnly = true)
    public Salidas.ListaCasos listar(long usuarioId, LlaveAbierta llave) {
        exigirAbierta(llave);
        List<Salidas.CasoResumen> lista = new ArrayList<>();
        for (Caso caso : casos.listar(usuarioId)) {
            lista.add(new Salidas.CasoResumen(caso.getId(), descifrarTitulo(llave, usuarioId, caso),
                    caso.getCreado(), caso.getActualizado()));
        }
        return new Salidas.ListaCasos(lista);
    }

    @Transactional(readOnly = true)
    public Salidas.CasoDetalle abrir(long usuarioId, LlaveAbierta llave, long casoId) {
        exigirAbierta(llave);
        Caso caso = casos.buscar(casoId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        List<Salidas.MensajeVista> vistas = new ArrayList<>();
        for (Mensaje m : mensajes.delCaso(casoId, usuarioId)) {
            vistas.add(vista(m, descifrarMensaje(llave, usuarioId, m)));
        }
        return new Salidas.CasoDetalle(caso.getId(), descifrarTitulo(llave, usuarioId, caso), caso.getCreado(),
                caso.getActualizado(), vistas, List.of(), List.of());
    }

    // ------------------------------------------------------------ escritura

    /** Caso nuevo con su primera pregunta y su respuesta; si el motor falla no queda nada. */
    @Transactional
    public Salidas.CasoCreado crear(long usuarioId, LlaveAbierta llave, String texto) {
        exigirAbierta(llave);
        long casoId = casos.siguienteId();
        Instant momentoPregunta = reloj.instant();
        String respuesta = generar(List.of(), texto);
        Instant momentoRespuesta = reloj.instant();

        long idPregunta = mensajes.siguienteId();
        long idRespuesta = mensajes.siguienteId();
        Cifrado titulo = cifrar(llave, Entradas.tituloInicial(texto), Aad.titulo(usuarioId, casoId));
        Cifrado pregunta = cifrar(llave, texto, Aad.mensaje(usuarioId, casoId, idPregunta, Aad.AUTOR_USUARIO));
        Cifrado cifrada = cifrar(llave, respuesta, Aad.mensaje(usuarioId, casoId, idRespuesta, Aad.AUTOR_MODELO));

        Caso caso = new Caso(casoId, usuarioId, titulo.iv(), titulo.datos(), momentoPregunta);
        caso.tocar(momentoRespuesta);
        casos.save(caso);
        mensajes.save(nuevo(idPregunta, casoId, Aad.AUTOR_USUARIO, pregunta, momentoPregunta));
        Mensaje guardada = mensajes.save(nuevo(idRespuesta, casoId, Aad.AUTOR_MODELO, cifrada, momentoRespuesta));
        return new Salidas.CasoCreado(casoId, vista(guardada, respuesta));
    }

    /** Agrega una pregunta y su respuesta a un caso, con los últimos 20 mensajes como contexto. */
    @Transactional
    public Salidas.ConRespuesta enviar(long usuarioId, LlaveAbierta llave, long casoId, String texto) {
        exigirAbierta(llave);
        Caso caso = casos.buscarParaActualizar(casoId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        List<Mensaje> previos = new ArrayList<>(
                mensajes.ultimos(casoId, usuarioId, PageRequest.of(0, MAX_CONTEXTO)));
        Collections.reverse(previos);
        List<Turno> contexto = turnos(llave, usuarioId, previos);

        Instant momentoPregunta = reloj.instant();
        String respuesta = generar(contexto, texto);
        Instant momentoRespuesta = reloj.instant();

        long idPregunta = mensajes.siguienteId();
        long idRespuesta = mensajes.siguienteId();
        Cifrado pregunta = cifrar(llave, texto, Aad.mensaje(usuarioId, casoId, idPregunta, Aad.AUTOR_USUARIO));
        Cifrado cifrada = cifrar(llave, respuesta, Aad.mensaje(usuarioId, casoId, idRespuesta, Aad.AUTOR_MODELO));

        mensajes.save(nuevo(idPregunta, casoId, Aad.AUTOR_USUARIO, pregunta, momentoPregunta));
        Mensaje guardada = mensajes.save(nuevo(idRespuesta, casoId, Aad.AUTOR_MODELO, cifrada, momentoRespuesta));
        caso.tocar(momentoRespuesta);
        return new Salidas.ConRespuesta(vista(guardada, respuesta));
    }

    /**
     * Vuelve a generar la última respuesta: mismo id, IV nuevo y sin valoración. El contexto es el
     * anterior a la última pregunta. 409 si el último mensaje no es del modelo.
     */
    @Transactional
    public Salidas.ConRespuesta regenerar(long usuarioId, LlaveAbierta llave, long casoId) {
        exigirAbierta(llave);
        Caso caso = casos.buscarParaActualizar(casoId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        // Más reciente primero: [respuesta, pregunta, contexto más reciente, ...].
        List<Mensaje> recientes = mensajes.ultimos(casoId, usuarioId, PageRequest.of(0, MAX_CONTEXTO + 2));
        if (recientes.size() < 2 || !recientes.get(0).esDelModelo() || recientes.get(1).esDelModelo()) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, MENSAJE_NO_REGENERABLE);
        }
        Mensaje ultima = recientes.get(0);
        String pregunta = descifrarMensaje(llave, usuarioId, recientes.get(1));
        List<Mensaje> previos = new ArrayList<>(recientes.subList(2, recientes.size()));
        Collections.reverse(previos);
        List<Turno> contexto = turnos(llave, usuarioId, previos);

        String respuesta = generar(contexto, pregunta);
        Instant ahora = reloj.instant();
        Cifrado cifrada = cifrar(llave, respuesta,
                Aad.mensaje(usuarioId, casoId, ultima.getId(), Aad.AUTOR_MODELO));
        ultima.reemplazarTexto(cifrada.iv(), cifrada.datos(), ahora);
        caso.tocar(ahora);
        return new Salidas.ConRespuesta(vista(ultima, respuesta));
    }

    /** Cambia el título; no modifica {@code actualizado}. */
    @Transactional
    public Salidas.ConTitulo renombrar(long usuarioId, LlaveAbierta llave, long casoId, String titulo) {
        exigirAbierta(llave);
        Caso caso = casos.buscarParaActualizar(casoId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        Cifrado cifrado = cifrar(llave, titulo, Aad.titulo(usuarioId, casoId));
        caso.cambiarTitulo(cifrado.iv(), cifrado.datos());
        return new Salidas.ConTitulo(titulo);
    }

    @Transactional
    public Salidas.Ok eliminar(long usuarioId, long casoId) {
        casos.buscarParaActualizar(casoId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        casos.eliminar(casoId, usuarioId);
        return new Salidas.Ok(true);
    }

    /**
     * Valora una respuesta del modelo ({@code 0} quita la valoración). No modifica {@code actualizado}.
     *
     * @param valor -1, 0 o 1, ya validado
     */
    @Transactional
    public Salidas.ConValoracion valorar(long usuarioId, long mensajeId, int valor) {
        Long casoId = mensajes.casoDe(mensajeId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        casos.buscarParaActualizar(casoId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        Mensaje mensaje = mensajes.buscar(mensajeId, usuarioId).orElseThrow(ServicioConsultas::noExiste);
        if (!mensaje.esDelModelo()) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, MENSAJE_SOLO_RESPUESTAS);
        }
        Short nueva = valor == 0 ? null : (short) valor;
        mensaje.valorar(nueva);
        return new Salidas.ConValoracion(nueva == null ? null : (int) nueva);
    }

    // ------------------------------------------------------------ motor

    /** Llama al motor; cualquier fallo o texto vacío es 502 y deshace la transacción. */
    private String generar(List<Turno> contexto, String pregunta) {
        String respuesta;
        try {
            respuesta = motor.responder(List.copyOf(contexto), pregunta);
        } catch (ErrorMotor e) {
            log.warn("El motor de respuestas falló (ocupado={}).", e.ocupado());
            throw e.ocupado() ? new ErrorNegocio(HttpStatus.SERVICE_UNAVAILABLE, MENSAJE_MOTOR_OCUPADO) : errorMotor();
        } catch (RuntimeException e) {
            // Solo la clase: el mensaje podría traer fragmentos de la consulta.
            log.warn("El motor de respuestas falló: {}", e.getClass().getName());
            throw errorMotor();
        }
        if (respuesta == null || respuesta.isBlank()) {
            log.warn("El motor de respuestas devolvió un texto vacío.");
            throw errorMotor();
        }
        return respuesta;
    }

    private static ErrorNegocio errorMotor() {
        return new ErrorNegocio(HttpStatus.BAD_GATEWAY, MENSAJE_MOTOR);
    }

    // ------------------------------------------------------------ cifrado

    private Cifrado cifrar(LlaveAbierta llave, String texto, byte[] aad) {
        return conLlave(llave, () -> cripto.cifrarTexto(llave, texto, aad));
    }

    private String descifrarTitulo(LlaveAbierta llave, long usuarioId, Caso caso) {
        return conLlave(llave, () -> cripto.descifrarTexto(llave,
                new Cifrado(caso.getTituloIv(), caso.getTituloCifrado()), Aad.titulo(usuarioId, caso.getId())));
    }

    private String descifrarMensaje(LlaveAbierta llave, long usuarioId, Mensaje m) {
        return conLlave(llave, () -> cripto.descifrarTexto(llave, new Cifrado(m.getIv(), m.getTextoCifrado()),
                Aad.mensaje(usuarioId, m.getCasoId(), m.getId(), m.getAutor())));
    }

    private List<Turno> turnos(LlaveAbierta llave, long usuarioId, List<Mensaje> previos) {
        List<Turno> turnos = new ArrayList<>(previos.size());
        for (Mensaje m : previos) {
            turnos.add(new Turno(m.getAutor(), descifrarMensaje(llave, usuarioId, m)));
        }
        return turnos;
    }

    /**
     * Un {@link ErrorCripto} con la llave cerrada es una sesión que terminó durante la petición
     * (401); con la llave abierta son datos alterados o ajenos (500 genérico, sin detalles).
     */
    private static <T> T conLlave(LlaveAbierta llave, Supplier<T> operacion) {
        try {
            return operacion.get();
        } catch (ErrorCripto e) {
            if (!llave.estaAbierta()) {
                throw sinSesion();
            }
            throw e;
        }
    }

    private static void exigirAbierta(LlaveAbierta llave) {
        if (!llave.estaAbierta()) {
            throw sinSesion();
        }
    }

    private static ErrorNegocio sinSesion() {
        return new ErrorNegocio(HttpStatus.UNAUTHORIZED, MENSAJE_SIN_SESION);
    }

    // ------------------------------------------------------------ apoyo

    static ErrorNegocio noExiste() {
        return new ErrorNegocio(HttpStatus.NOT_FOUND, MENSAJE_NO_EXISTE);
    }

    private static Mensaje nuevo(long id, long casoId, String autor, Cifrado cifrado, Instant creado) {
        return new Mensaje(id, casoId, autor, cifrado.iv(), cifrado.datos(), creado);
    }

    private static Salidas.MensajeVista vista(Mensaje m, String texto) {
        Short v = m.getValoracion();
        return new Salidas.MensajeVista(m.getId(), m.getAutor(), texto, m.getCreado(),
                v == null ? null : v.intValue(), List.of());
    }
}
