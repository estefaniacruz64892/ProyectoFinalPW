package co.tizaia.consultas;

import java.util.List;

/**
 * Genera la respuesta a una pregunta. {@code contexto} son los mensajes previos del caso (los
 * últimos 20, del más antiguo al más reciente, sin incluir la pregunta). Si falla o devuelve un
 * texto vacío, el servicio deshace todo y responde 502.
 */
public interface MotorRespuesta {

    String responder(List<Turno> contexto, String pregunta);
}
