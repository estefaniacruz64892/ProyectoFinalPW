package co.tizaia.usuarios;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.cripto.Cifrado;
import co.tizaia.cripto.CodigoRecuperacion;
import co.tizaia.cripto.ErrorCripto;
import co.tizaia.cripto.LlaveAbierta;
import co.tizaia.cripto.ServicioCripto;
import co.tizaia.cripto.ServicioLlaves;
import co.tizaia.cripto.SobreLlave;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Reglas de negocio de las cuentas: registro, autenticación, recuperación, cambio de
 * contraseña, emisión de código y perfil. No toca la sesión HTTP ni el límite de intentos
 * (eso es de {@link AccesoControlador}).
 *
 * <p>Los métodos que cambian credenciales bloquean la fila {@code usuario}
 * ({@code PESSIMISTIC_WRITE}) antes de leer nada. Los eventos de auditoría se registran con
 * {@link ServicioAuditoria}, que siempre escribe después de terminar la transacción.
 */
@Service
public class ServicioCuentas {

    static final String MENSAJE_CREDENCIALES = "Correo o contraseña incorrectos.";
    static final String MENSAJE_RECUPERACION = "El correo o el código no son válidos.";
    static final String MENSAJE_SIN_SESION = "Debes iniciar sesión para continuar.";
    static final String MENSAJE_ACTUAL = "La contraseña actual no es correcta.";
    static final String MENSAJE_NUEVA_IGUAL = "La nueva contraseña debe ser distinta de la actual.";
    static final String MENSAJE_CORREO_USADO = "Este correo ya está registrado.";

    static final String ADMIN_NOMBRE = "Administración";
    static final String ADMIN_INSTITUCION = "Tiza IA";
    static final String ADMIN_CARGO = "Administración";

    /** Cuenta recién creada: la DEK queda abierta y pasa a ser de quien la reciba (debe cerrarla). */
    public record Registrado(long usuarioId, int versionSeguridad, LlaveAbierta dek, String codigoRecuperacion) {
        @Override
        public String toString() {
            return "Registrado[***]";
        }
    }

    /** Cuenta autenticada con su DEK abierta; quien la reciba debe cerrarla si no la entrega a la sesión. */
    public record Autenticado(CuentaActual cuenta, LlaveAbierta dek) {
        @Override
        public String toString() {
            return "Autenticado[***]";
        }
    }

    public record Recuperado(long usuarioId, String codigoRecuperacion) {
        @Override
        public String toString() {
            return "Recuperado[***]";
        }
    }

    private final RepositorioUsuarios usuarios;
    private final RepositorioLlaves repositorioLlaves;
    private final ServicioRoles roles;
    private final ServicioCripto cripto;
    private final ServicioLlaves llaves;
    private final PasswordEncoder encoder;
    private final ServicioAuditoria auditoria;
    private final EmisorEnlaces enlaces;
    private final Clock reloj;

    private volatile String hashSenuelo;

    public ServicioCuentas(RepositorioUsuarios usuarios, RepositorioLlaves repositorioLlaves,
                           ServicioRoles roles, ServicioCripto cripto, ServicioLlaves llaves,
                           PasswordEncoder encoder, ServicioAuditoria auditoria, EmisorEnlaces enlaces,
                           Clock reloj) {
        this.usuarios = usuarios;
        this.repositorioLlaves = repositorioLlaves;
        this.roles = roles;
        this.cripto = cripto;
        this.llaves = llaves;
        this.encoder = encoder;
        this.auditoria = auditoria;
        this.enlaces = enlaces;
        this.reloj = reloj;
    }

    // ------------------------------------------------------------ registro

    /** Crea la cuenta con su DEK, sus dos sobres y el código de recuperación. Entrada ya validada. */
    @Transactional
    public Registrado registrar(Solicitudes.Registro s, String ip) {
        if (usuarios.existsByEmail(s.email())) {
            throw correoUsado();
        }
        long id = usuarios.siguienteId();
        String hash = encoder.encode(s.password());
        Instant ahora = reloj.instant();
        LlaveAbierta dek = cripto.nuevaDek();
        char[] password = s.password().toCharArray();
        try (CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
            SobreLlave sobrePassword = llaves.envolverConPassword(dek, password, id);
            SobreLlave sobreCodigo = llaves.envolverConCodigo(dek, codigo, id);
            Cifrado respaldo = llaves.envolverConServidor(dek, id);
            usuarios.save(new Usuario(id, s.email(), s.nombre(), s.institucion(), s.cargo(), hash,
                    Roles.USUARIO, ahora));
            repositorioLlaves.save(new LlaveUsuario(id, sobrePassword, sobreCodigo, respaldo, ahora));
            // La restricción única decide ante dos registros simultáneos del mismo correo.
            usuarios.flush();
            auditoria.registrar(TipoEvento.REGISTRO, id, s.email(), ip, "Cuenta creada");
            // El enlace de confirmación sale solo si la cuenta llega a confirmarse (después del commit).
            enlaces.enviarVerificacion(id, s.email(), s.nombre());
            cerrarSiNoHayCommit(dek);
            return new Registrado(id, 0, dek, codigo.texto());
        } catch (DataIntegrityViolationException e) {
            dek.close();
            throw correoUsado();
        } catch (RuntimeException e) {
            dek.close();
            throw e;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    /**
     * Crea el administrador inicial: rol admin, DEK propia y sin código de recuperación.
     *
     * @return {@code false} si el correo ya existe (no se toca la cuenta existente)
     */
    @Transactional
    public boolean crearAdmin(String email, String password) {
        if (usuarios.existsByEmail(email)) {
            return false;
        }
        long id = usuarios.siguienteId();
        String hash = encoder.encode(password);
        Instant ahora = reloj.instant();
        char[] chars = password.toCharArray();
        try (LlaveAbierta dek = cripto.nuevaDek()) {
            SobreLlave sobrePassword = llaves.envolverConPassword(dek, chars, id);
            usuarios.save(new Usuario(id, email, ADMIN_NOMBRE, ADMIN_INSTITUCION, ADMIN_CARGO, hash,
                    Roles.ADMIN, ahora));
            repositorioLlaves.save(new LlaveUsuario(id, sobrePassword, null,
                    llaves.envolverConServidor(dek, id), ahora));
            usuarios.flush();
            auditoria.registrar(TipoEvento.REGISTRO, id, email, null, "Administrador inicial");
            return true;
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    // ------------------------------------------------------------ login

    /**
     * Verifica las credenciales y abre la DEK. Correo inexistente, cuenta suspendida o contraseña
     * errada responden igual (401) y todos ejecutan un BCrypt. Un {@link ErrorCripto} al abrir la
     * DEK con la contraseña correcta NO es "contraseña errada": se propaga y sale como 500 genérico.
     * No usa transacción: el PBKDF2 no debe retener una conexión.
     */
    public Autenticado autenticar(String email, String password, String ip) {
        Optional<Usuario> encontrado = usuarios.findByEmail(email);
        Usuario usuario = encontrado.orElse(null);
        boolean activo = usuario != null && usuario.estaActivo();
        boolean coincide = coincide(password, activo ? usuario.getPasswordHash() : senuelo());
        if (!activo || !coincide) {
            String motivo = usuario == null ? "correo desconocido" : !activo ? "cuenta suspendida" : "contraseña errada";
            auditoria.registrar(TipoEvento.LOGIN_FALLIDO, usuario == null ? null : usuario.getId(), email, ip,
                    "Credenciales rechazadas: " + motivo);
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, MENSAJE_CREDENCIALES);
        }
        LlaveUsuario llave = repositorioLlaves.findById(usuario.getId())
                .orElseThrow(() -> new IllegalStateException("La cuenta no tiene llaves."));
        char[] chars = password.toCharArray();
        LlaveAbierta dek;
        try {
            dek = llaves.abrirConPassword(llave.sobrePassword(), chars, usuario.getId());
        } finally {
            Arrays.fill(chars, '\0');
        }
        try {
            return new Autenticado(roles.cuenta(usuario), dek);
        } catch (RuntimeException e) {
            dek.close();
            throw e;
        }
    }

    /**
     * Crea el respaldo de la DEK con la llave del servidor si la cuenta aún no lo tiene (cuentas
     * anteriores a la recuperación por correo). Se llama tras autenticar, con la DEK ya abierta.
     */
    @Transactional
    public void asegurarRespaldo(long usuarioId, LlaveAbierta dek) {
        LlaveUsuario llave = repositorioLlaves.findById(usuarioId).orElse(null);
        if (llave == null || llave.sobreRespaldo().isPresent()) {
            return;
        }
        llave.reemplazarRespaldo(llaves.envolverConServidor(dek, usuarioId), reloj.instant());
    }

    // ------------------------------------------------------------ recuperación

    /**
     * Restablece la contraseña con el código de recuperación: re-envuelve la MISMA DEK con la
     * contraseña nueva y un código nuevo, cambia el hash y sube la versión de seguridad. Bloquea
     * la fila antes de leer el sobre, así que de dos recuperaciones simultáneas con el mismo
     * código solo una gana. Todo fallo es el mismo 400 sin pistas. Quien llama cierra después
     * las sesiones del usuario (tras el commit).
     */
    @Transactional
    public Recuperado recuperar(Solicitudes.Recuperar s, String ip) {
        Long id = usuarios.idPorEmail(s.email()).orElse(null);
        if (id == null) {
            throw falloRecuperacion(null, s.email(), ip, "correo desconocido");
        }
        Usuario usuario = usuarios.findByIdParaActualizar(id).orElse(null);
        if (usuario == null || !usuario.estaActivo()) {
            throw falloRecuperacion(id, s.email(), ip, "cuenta suspendida");
        }
        LlaveUsuario llave = repositorioLlaves.findById(id).orElse(null);
        SobreLlave sobreCodigo = llave == null ? null : llave.sobreCodigo().orElse(null);
        if (sobreCodigo == null) {
            throw falloRecuperacion(id, s.email(), ip, "sin código de recuperación");
        }
        Optional<CodigoRecuperacion> leido = CodigoRecuperacion.leer(s.codigo());
        if (leido.isEmpty()) {
            throw falloRecuperacion(id, s.email(), ip, "código con formato inválido");
        }
        LlaveAbierta dek;
        try (CodigoRecuperacion codigo = leido.get()) {
            dek = llaves.abrirConCodigo(sobreCodigo, codigo, id);
        } catch (ErrorCripto e) {
            throw falloRecuperacion(id, s.email(), ip, "código errado");
        }
        char[] password = s.password().toCharArray();
        try (dek; CodigoRecuperacion nuevo = cripto.nuevoCodigo()) {
            Instant ahora = reloj.instant();
            llave.reemplazarSobrePassword(llaves.envolverConPassword(dek, password, id), ahora);
            llave.reemplazarSobreCodigo(llaves.envolverConCodigo(dek, nuevo, id), ahora);
            llave.reemplazarRespaldo(llaves.envolverConServidor(dek, id), ahora);
            usuario.cambiarPasswordHash(encoder.encode(s.password()));
            auditoria.registrar(TipoEvento.RECUPERACION_OK, id, s.email(), ip,
                    "Contraseña restablecida con el código");
            return new Recuperado(id, nuevo.texto());
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private ErrorNegocio falloRecuperacion(Long usuarioId, String email, String ip, String motivo) {
        auditoria.registrarSiempre(TipoEvento.RECUPERACION_FALLIDA, usuarioId, email, ip,
                "Recuperación rechazada: " + motivo);
        return new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_RECUPERACION);
    }

    // ------------------------------------------------------------ sesión iniciada

    /**
     * Cambia la contraseña re-envolviendo la MISMA DEK de la sesión. Devuelve la nueva
     * versión de seguridad; quien llama la anota en la sesión actual y cierra las otras.
     */
    @Transactional
    public int cambiarPassword(long usuarioId, LlaveAbierta dekSesion, Solicitudes.Password s, String ip) {
        Usuario usuario = bloquear(usuarioId);
        exigirActual(usuario, s.actual(), ip, "cambio de contraseña");
        if (s.nueva().equals(s.actual())) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_NUEVA_IGUAL, Map.of("nueva", MENSAJE_NUEVA_IGUAL));
        }
        LlaveUsuario llave = repositorioLlaves.findById(usuarioId)
                .orElseThrow(() -> new IllegalStateException("La cuenta no tiene llaves."));
        char[] nueva = s.nueva().toCharArray();
        try {
            llave.reemplazarSobrePassword(llaves.envolverConPassword(dekSesion, nueva, usuarioId), reloj.instant());
        } finally {
            Arrays.fill(nueva, '\0');
        }
        usuario.cambiarPasswordHash(encoder.encode(s.nueva()));
        auditoria.registrar(TipoEvento.PASSWORD_CAMBIADA, usuarioId, usuario.getEmail(), ip,
                "Contraseña cambiada");
        return usuario.getVersionSeguridad();
    }

    /** Emite un código de recuperación nuevo (reemplaza al anterior) tras verificar la contraseña actual. */
    @Transactional
    public String emitirCodigo(long usuarioId, LlaveAbierta dekSesion, String actual, String ip) {
        Usuario usuario = bloquear(usuarioId);
        exigirActual(usuario, actual, ip, "emisión de código");
        LlaveUsuario llave = repositorioLlaves.findById(usuarioId)
                .orElseThrow(() -> new IllegalStateException("La cuenta no tiene llaves."));
        try (CodigoRecuperacion codigo = cripto.nuevoCodigo()) {
            llave.reemplazarSobreCodigo(llaves.envolverConCodigo(dekSesion, codigo, usuarioId), reloj.instant());
            auditoria.registrar(TipoEvento.CODIGO_EMITIDO, usuarioId, usuario.getEmail(), ip,
                    "Código de recuperación emitido");
            return codigo.texto();
        }
    }

    /** Edita nombre, institución y cargo. Bloquea la fila para no pisar un cambio de contraseña simultáneo. */
    @Transactional
    public void actualizarPerfil(long usuarioId, Solicitudes.Perfil perfil) {
        bloquear(usuarioId).actualizarPerfil(perfil.nombre(), perfil.institucion(), perfil.cargo());
    }

    // ------------------------------------------------------------ apoyo

    Usuario bloquear(long usuarioId) {
        return usuarios.findByIdParaActualizar(usuarioId)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.UNAUTHORIZED, MENSAJE_SIN_SESION));
    }

    void exigirActual(Usuario usuario, String actual, String ip, String operacion) {
        if (!coincide(actual, usuario.getPasswordHash())) {
            auditoria.registrarSiempre(TipoEvento.LOGIN_FALLIDO, usuario.getId(), usuario.getEmail(), ip,
                    "Contraseña actual errada en " + operacion);
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_ACTUAL, Map.of("actual", MENSAJE_ACTUAL));
        }
    }

    /**
     * Compara con BCrypt. Una contraseña de más de 72 bytes nunca puede ser la correcta (BCrypt
     * la rechazaría con una excepción): cuenta como fallo, pero se ejecuta un BCrypt igualmente
     * para no distinguirla por el tiempo.
     */
    private boolean coincide(String password, String hash) {
        if (Validador.excedeBytes(password)) {
            encoder.matches("senuelo", senuelo());
            return false;
        }
        return encoder.matches(password, hash);
    }

    /** Hash BCrypt de un valor aleatorio, creado una vez: gasta el mismo tiempo que uno real. */
    private String senuelo() {
        String hash = hashSenuelo;
        if (hash == null) {
            synchronized (this) {
                if (hashSenuelo == null) {
                    hashSenuelo = encoder.encode(UUID.randomUUID().toString());
                }
                hash = hashSenuelo;
            }
        }
        return hash;
    }

    static ErrorNegocio correoUsado() {
        return new ErrorNegocio(HttpStatus.CONFLICT, MENSAJE_CORREO_USADO, Map.of("email", MENSAJE_CORREO_USADO));
    }

    /** Si la transacción no termina en commit, la DEK entregada no llegará a ninguna sesión: se cierra. */
    private static void cerrarSiNoHayCommit(LlaveAbierta dek) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int estado) {
                    if (estado != STATUS_COMMITTED) {
                        dek.close();
                    }
                }
            });
        }
    }
}
