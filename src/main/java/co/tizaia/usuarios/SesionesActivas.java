package co.tizaia.usuarios;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Registro de las sesiones HTTP vivas de cada usuario, para poder cerrarlas de verdad (el
 * contenedor borra la {@code LlaveAbierta} al desvincularla) al suspender, cambiar la contraseña
 * o recuperar. El contenedor avisa por {@link HttpSessionListener} cuando una sesión expira o se
 * invalida, y entonces se quita del registro.
 *
 * <p>Las sesiones se identifican por el propio objeto (no por su id), así que seguir
 * funcionando si el contenedor cambiara el id. Todo acceso al mapa es sincronizado; la
 * invalidación se hace fuera del bloqueo (el contenedor vuelve a llamar al listener).
 */
@Component
public class SesionesActivas implements HttpSessionListener {

    private final Map<Long, Set<HttpSession>> porUsuario = new HashMap<>();
    private final Map<HttpSession, Long> usuarioPorSesion = new HashMap<>();

    /** Asocia la sesión con el usuario autenticado. */
    public synchronized void registrar(long usuarioId, HttpSession sesion) {
        Long previo = usuarioPorSesion.put(sesion, usuarioId);
        if (previo != null && previo != usuarioId) {
            quitarDeUsuario(previo, sesion);
        }
        porUsuario.computeIfAbsent(usuarioId, id -> new HashSet<>()).add(sesion);
    }

    /** Cantidad de sesiones registradas del usuario. */
    public synchronized int cantidad(long usuarioId) {
        Set<HttpSession> sesiones = porUsuario.get(usuarioId);
        return sesiones == null ? 0 : sesiones.size();
    }

    /** Invalida todas las sesiones del usuario. */
    public void invalidarTodas(long usuarioId) {
        invalidarLote(retirar(usuarioId, null));
    }

    /** Invalida todas las sesiones del usuario menos la indicada. */
    public void invalidarOtras(long usuarioId, HttpSession sesionActual) {
        invalidarLote(retirar(usuarioId, sesionActual));
    }

    /** Quita la sesión del registro y la invalida; tolera una sesión ya invalidada. */
    public void invalidar(HttpSession sesion) {
        quitar(sesion);
        invalidarLote(List.of(sesion));
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent evento) {
        quitar(evento.getSession());
    }

    private synchronized void quitar(HttpSession sesion) {
        Long usuarioId = usuarioPorSesion.remove(sesion);
        if (usuarioId != null) {
            quitarDeUsuario(usuarioId, sesion);
        }
    }

    private void quitarDeUsuario(long usuarioId, HttpSession sesion) {
        Set<HttpSession> sesiones = porUsuario.get(usuarioId);
        if (sesiones != null) {
            sesiones.remove(sesion);
            if (sesiones.isEmpty()) {
                porUsuario.remove(usuarioId);
            }
        }
    }

    /** Saca del registro las sesiones del usuario (menos {@code conservar}) y las devuelve. */
    private synchronized List<HttpSession> retirar(long usuarioId, HttpSession conservar) {
        Set<HttpSession> sesiones = porUsuario.get(usuarioId);
        if (sesiones == null) {
            return List.of();
        }
        List<HttpSession> lote = new ArrayList<>();
        for (HttpSession s : sesiones) {
            if (s != conservar) {
                lote.add(s);
            }
        }
        for (HttpSession s : lote) {
            usuarioPorSesion.remove(s);
            sesiones.remove(s);
        }
        if (sesiones.isEmpty()) {
            porUsuario.remove(usuarioId);
        }
        return lote;
    }

    private static void invalidarLote(List<HttpSession> sesiones) {
        for (HttpSession s : sesiones) {
            try {
                s.invalidate();
            } catch (IllegalStateException yaInvalidada) {
                // Expiró o se cerró en paralelo: justo lo que se quería.
            }
        }
    }
}
