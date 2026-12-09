package co.tizaia.usuarios;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.cripto.Cifrado;
import co.tizaia.cripto.ErrorCripto;
import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioLlaves;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Confirmación del correo, corrección del correo y recuperación de la contraseña por correo. Los
 * enlaces llevan un token de un solo uso (ver {@link TokensCorreo}). Todo fallo de un enlace es el
 * mismo 400 genérico, y ninguna respuesta revela si un correo existe.
 *
 * <p>La recuperación por correo abre la DEK con el respaldo del servidor y la re-envuelve con la
 * contraseña nueva: el historial se conserva. El código de recuperación no cambia.
 */
@Service
public class ServicioCorreoCuentas {

    static final String MENSAJE_ENLACE = "El enlace no es válido o ya venció.";
    static final String MENSAJE_YA_CONFIRMADO = "Tu correo ya está confirmado.";

    private final RepositorioUsuarios usuarios;
    private final RepositorioLlaves repositorioLlaves;
    private final ServicioCuentas cuentas;
    private final ServicioLlaves llaves;
    private final TokensCorreo tokens;
    private final EmisorEnlaces enlaces;
    private final PasswordEncoder encoder;
    private final ServicioAuditoria auditoria;
    private final Clock reloj;

    public ServicioCorreoCuentas(RepositorioUsuarios usuarios, RepositorioLlaves repositorioLlaves,
                                 ServicioCuentas cuentas, ServicioLlaves llaves, TokensCorreo tokens,
                                 EmisorEnlaces enlaces, PasswordEncoder encoder, ServicioAuditoria auditoria,
                                 Clock reloj) {
        this.usuarios = usuarios;
        this.repositorioLlaves = repositorioLlaves;
        this.cuentas = cuentas;
        this.llaves = llaves;
        this.tokens = tokens;
        this.enlaces = enlaces;
        this.encoder = encoder;
        this.auditoria = auditoria;
        this.reloj = reloj;
    }

    // ------------------------------------------------------------ verificación

    /** Confirma el correo con el token del enlace. Solo vale si sigue siendo el correo actual de la cuenta. */
    @Transactional
    public void verificar(String token, String ip) {
        TokensCorreo.Fila fila = tokens.buscar(token).orElseThrow(ServicioCorreoCuentas::enlaceInvalido);
        Instant ahora = reloj.instant();
        Usuario usuario = usuarios.findByIdParaActualizar(fila.usuarioId())
                .orElseThrow(ServicioCorreoCuentas::enlaceInvalido);
        if (!TokensCorreo.VERIFICAR.equals(fila.tipo()) || fila.usado() != null || !ahora.isBefore(fila.vence())
                || !fila.email().equals(usuario.getEmail()) || !usuario.estaActivo()) {
            throw enlaceInvalido();
        }
        if (!tokens.consumir(fila.id())) {
            throw enlaceInvalido();
        }
        usuario.marcarEmailVerificado(ahora);
        auditoria.registrar(TipoEvento.CORREO_VERIFICADO, usuario.getId(), usuario.getEmail(), ip,
                "Correo confirmado");
    }

    /** Reenvía el enlace de confirmación al correo actual; invalida los anteriores. */
    @Transactional
    public void reenviarVerificacion(long usuarioId) {
        Usuario usuario = cuentas.bloquear(usuarioId);
        if (usuario.tieneEmailVerificado()) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, MENSAJE_YA_CONFIRMADO);
        }
        enlaces.enviarVerificacion(usuarioId, usuario.getEmail(), usuario.getNombre());
    }

    /**
     * Corrige el correo de la cuenta (por ejemplo, uno mal escrito al registrarse): exige la contraseña
     * actual, deja el correo sin confirmar, invalida todos los enlaces pendientes y envía uno nuevo.
     */
    @Transactional
    public void cambiarCorreo(long usuarioId, Solicitudes.CambioCorreo s, String ip) {
        Usuario usuario = cuentas.bloquear(usuarioId);
        cuentas.exigirActual(usuario, s.actual(), ip, "cambio de correo");
        if (s.email().equals(usuario.getEmail())) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, Validador.MENSAJE_GENERAL,
                    Map.of("email", Validador.CORREO_IGUAL));
        }
        if (usuarios.existsByEmail(s.email())) {
            throw ServicioCuentas.correoUsado();
        }
        usuario.cambiarEmail(s.email());
        try {
            // La restricción única decide ante dos cambios simultáneos al mismo correo.
            usuarios.flush();
        } catch (DataIntegrityViolationException e) {
            throw ServicioCuentas.correoUsado();
        }
        tokens.invalidarPendientes(usuarioId, null);
        enlaces.enviarVerificacion(usuarioId, usuario.getEmail(), usuario.getNombre());
        auditoria.registrar(TipoEvento.CORREO_CAMBIADO, usuarioId, usuario.getEmail(), ip,
                "Correo de la cuenta cambiado; pendiente de confirmar");
    }

    // ------------------------------------------------------------ recuperación

    /**
     * Pide el enlace de recuperación. Solo envía si la cuenta existe, está activa, tiene el correo
     * confirmado y tiene respaldo; en cualquier otro caso no hace nada visible (quien llama responde
     * siempre lo mismo).
     */
    @Transactional
    public void solicitarRecuperacion(String email, String ip) {
        Optional<Usuario> encontrado = usuarios.findByEmail(email);
        Usuario usuario = encontrado.orElse(null);
        boolean elegible = usuario != null && usuario.estaActivo() && usuario.tieneEmailVerificado()
                && repositorioLlaves.findById(usuario.getId()).map(l -> l.sobreRespaldo().isPresent()).orElse(false);
        if (!elegible) {
            return;
        }
        enlaces.enviarRecuperacion(usuario.getId(), usuario.getEmail(), usuario.getNombre());
        auditoria.registrar(TipoEvento.RECUPERACION_SOLICITADA, usuario.getId(), usuario.getEmail(), ip,
                "Enlace de recuperación enviado");
    }

    /**
     * Restablece la contraseña con el enlace del correo. Devuelve el id del usuario; quien llama cierra
     * después (tras el commit) todas sus sesiones.
     */
    @Transactional
    public long recuperarPorCorreo(Solicitudes.RecuperarCorreo s, String ip) {
        TokensCorreo.Fila fila = tokens.buscar(s.token()).orElse(null);
        if (fila == null) {
            throw falloEnlace(null, ip, "enlace desconocido");
        }
        long id = fila.usuarioId();
        Usuario usuario = usuarios.findByIdParaActualizar(id).orElse(null);
        if (usuario == null) {
            throw falloEnlace(null, ip, "cuenta inexistente");
        }
        Instant ahora = reloj.instant();
        if (!TokensCorreo.RECUPERAR.equals(fila.tipo())) {
            throw falloEnlace(usuario, ip, "enlace de otro tipo");
        }
        if (fila.usado() != null) {
            throw falloEnlace(usuario, ip, "enlace ya usado");
        }
        if (!ahora.isBefore(fila.vence())) {
            throw falloEnlace(usuario, ip, "enlace vencido");
        }
        if (!usuario.estaActivo() || !usuario.tieneEmailVerificado() || !fila.email().equals(usuario.getEmail())) {
            throw falloEnlace(usuario, ip, "cuenta no elegible");
        }
        LlaveUsuario llave = repositorioLlaves.findById(id).orElse(null);
        Cifrado respaldo = llave == null ? null : llave.sobreRespaldo().orElse(null);
        if (respaldo == null) {
            throw falloEnlace(usuario, ip, "sin respaldo de la llave");
        }
        // El consumo atómico decide ante dos envíos simultáneos del mismo enlace.
        if (!tokens.consumir(fila.id())) {
            throw falloEnlace(usuario, ip, "enlace ya usado");
        }
        LlaveAbierta dek;
        try {
            dek = llaves.abrirConServidor(respaldo, id);
        } catch (ErrorCripto e) {
            throw falloEnlace(usuario, ip, "respaldo ilegible");
        }
        char[] password = s.password().toCharArray();
        try (dek) {
            llave.reemplazarSobrePassword(llaves.envolverConPassword(dek, password, id), ahora);
            usuario.cambiarPasswordHash(encoder.encode(s.password()));
        } finally {
            Arrays.fill(password, '\0');
        }
        tokens.invalidarPendientes(id, TokensCorreo.RECUPERAR);
        auditoria.registrar(TipoEvento.RECUPERACION_OK, id, usuario.getEmail(), ip,
                "Contraseña restablecida por correo");
        return id;
    }

    private ErrorNegocio falloEnlace(Usuario usuario, String ip, String motivo) {
        auditoria.registrarSiempre(TipoEvento.RECUPERACION_FALLIDA, usuario == null ? null : usuario.getId(),
                usuario == null ? null : usuario.getEmail(), ip, "Recuperación por correo rechazada: " + motivo);
        return enlaceInvalido();
    }

    private static ErrorNegocio enlaceInvalido() {
        return new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_ENLACE);
    }
}
