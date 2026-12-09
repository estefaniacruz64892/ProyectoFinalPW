package co.tizaia.usuarios;

import static co.tizaia.usuarios.SesionPeticion.cuentaDe;
import static co.tizaia.usuarios.SesionPeticion.llaveDe;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.cripto.LlaveAbierta;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints de cuentas y sesión ({@code /api/auth/*}, contrato técnico, sección 5). Es fino:
 * valida, aplica el límite de intentos, delega en {@link ServicioCuentas} y administra la
 * sesión. El límite se RESERVA antes de verificar y solo se libera si el intento tuvo éxito o
 * falló por causas internas.
 */
@RestController
@RequestMapping("/api/auth")
public class AccesoControlador {

    static final String MENSAJE_LIMITE = "Demasiados intentos. Intenta de nuevo en unos minutos.";
    static final String RUTA_PLANES = "/planes";
    static final String RUTA_LOGIN = "/login";

    private static final Logger log = LoggerFactory.getLogger(AccesoControlador.class);

    static final String MENSAJE_SOLICITUD_ENLACE =
            "Si el correo está registrado y confirmado, te enviamos un enlace. Vence en 30 minutos.";

    private final ServicioCuentas cuentas;
    private final ServicioCorreoCuentas correoCuentas;
    private final LimiteIntentos limite;
    private final Autenticar autenticar;
    private final SesionesActivas sesiones;
    private final ServicioAuditoria auditoria;

    public AccesoControlador(ServicioCuentas cuentas, ServicioCorreoCuentas correoCuentas, LimiteIntentos limite,
                             Autenticar autenticar, SesionesActivas sesiones, ServicioAuditoria auditoria) {
        this.cuentas = cuentas;
        this.correoCuentas = correoCuentas;
        this.limite = limite;
        this.autenticar = autenticar;
        this.sesiones = sesiones;
        this.auditoria = auditoria;
    }

    // ------------------------------------------------------------ públicos

    @PostMapping("/registro")
    public ResponseEntity<Respuestas.ConCodigo> registro(@RequestBody Solicitudes.Registro cuerpo,
                                                         HttpServletRequest peticion, HttpServletResponse respuesta) {
        Solicitudes.Registro s = Validador.registro(
                Objects.requireNonNullElse(cuerpo, new Solicitudes.Registro(null, null, null, null, null, null, null, null, null)));
        String ip = ServicioAuditoria.ipDe(peticion);
        // Cada intento de registro cuenta (es un límite por IP, no por fallos): nunca se libera.
        reservar(LimiteIntentos.Ambito.REGISTRO, null, ip, s.email(), null);
        ServicioCuentas.Registrado registrado = cuentas.registrar(s, ip);
        // Si abrir la sesión falla, Autenticar cierra la DEK.
        autenticar.iniciar(peticion, respuesta, registrado.usuarioId(), registrado.versionSeguridad(),
                registrado.dek());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new Respuestas.ConCodigo(RUTA_PLANES, registrado.codigoRecuperacion()));
    }

    @PostMapping("/login")
    public Respuestas.Siguiente login(@RequestBody Solicitudes.Login cuerpo,
                                      HttpServletRequest peticion, HttpServletResponse respuesta) {
        Solicitudes.Login s = Validador.login(Objects.requireNonNullElse(cuerpo, new Solicitudes.Login(null, null)));
        String ip = ServicioAuditoria.ipDe(peticion);
        LimiteIntentos.Reserva reserva = reservar(LimiteIntentos.Ambito.LOGIN, s.email(), ip, s.email(), null);
        ServicioCuentas.Autenticado autenticado;
        try {
            autenticado = cuentas.autenticar(s.email(), s.password(), ip);
        } catch (ErrorNegocio fallo) {
            throw fallo; // Credenciales rechazadas: el intento queda contado.
        } catch (RuntimeException interno) {
            reserva.liberar(); // No fue culpa de quien intenta (por ejemplo, un ErrorCripto): 500 genérico.
            throw interno;
        }
        CuentaActual cuenta = autenticado.cuenta();
        asegurarRespaldo(cuenta.id(), autenticado.dek());
        try {
            autenticar.iniciar(peticion, respuesta, cuenta.id(), cuenta.versionSeguridad(), autenticado.dek());
        } catch (RuntimeException interno) {
            reserva.liberar();
            throw interno;
        }
        reserva.exito();
        auditoria.registrar(TipoEvento.LOGIN_OK, cuenta.id(), cuenta.email(), ip, "Inicio de sesión");
        return new Respuestas.Siguiente(ServicioRoles.destinoInicial(cuenta));
    }

    @PostMapping("/logout")
    public Respuestas.Siguiente logout(HttpServletRequest peticion) {
        CuentaActual cuenta = CuentaActual.desde(peticion);
        if (cuenta != null) {
            auditoria.registrar(TipoEvento.LOGOUT, cuenta.id(), cuenta.email(),
                    ServicioAuditoria.ipDe(peticion), "Sesión cerrada");
        }
        autenticar.cerrar(peticion);
        return new Respuestas.Siguiente(RUTA_LOGIN);
    }

    @PostMapping("/recuperar")
    public Respuestas.ConCodigo recuperar(@RequestBody Solicitudes.Recuperar cuerpo, HttpServletRequest peticion) {
        // El formato se valida antes del límite: sus errores no cuentan como intento.
        Solicitudes.Recuperar s = Validador.recuperar(
                Objects.requireNonNullElse(cuerpo, new Solicitudes.Recuperar(null, null, null, null)));
        String ip = ServicioAuditoria.ipDe(peticion);
        LimiteIntentos.Reserva reserva = reservar(LimiteIntentos.Ambito.RECUPERACION, s.email(), ip, s.email(), null);
        ServicioCuentas.Recuperado recuperado;
        try {
            recuperado = cuentas.recuperar(s, ip);
        } catch (ErrorNegocio fallo) {
            throw fallo;
        } catch (RuntimeException interno) {
            reserva.liberar();
            throw interno;
        }
        reserva.exito();
        // La transacción ya terminó: ahora sí se cierran todas las sesiones de la cuenta.
        sesiones.invalidarTodas(recuperado.usuarioId());
        return new Respuestas.ConCodigo(RUTA_LOGIN, recuperado.codigoRecuperacion());
    }

    /** Solicita el enlace de recuperación por correo. Responde siempre lo mismo, exista o no la cuenta. */
    @PostMapping("/recuperar/solicitar")
    public Respuestas.Mensaje solicitarEnlace(@RequestBody Solicitudes.SolicitudEnlace cuerpo,
                                              HttpServletRequest peticion) {
        Solicitudes.SolicitudEnlace s = Validador.solicitudEnlace(
                Objects.requireNonNullElse(cuerpo, new Solicitudes.SolicitudEnlace(null)));
        String ip = ServicioAuditoria.ipDe(peticion);
        // Cada solicitud cuenta (exista o no el correo): evita el envío masivo y no distingue cuentas.
        reservar(LimiteIntentos.Ambito.SOLICITUD_ENLACE, s.email(), ip, s.email(), null);
        correoCuentas.solicitarRecuperacion(s.email(), ip);
        return new Respuestas.Mensaje(MENSAJE_SOLICITUD_ENLACE);
    }

    /** Elige una contraseña nueva con el enlace recibido por correo. */
    @PostMapping("/recuperar/correo")
    public Respuestas.Siguiente recuperarPorCorreo(@RequestBody Solicitudes.RecuperarCorreo cuerpo,
                                                   HttpServletRequest peticion) {
        Solicitudes.RecuperarCorreo s = Validador.recuperarCorreo(
                Objects.requireNonNullElse(cuerpo, new Solicitudes.RecuperarCorreo(null, null, null)));
        String ip = ServicioAuditoria.ipDe(peticion);
        reservar(LimiteIntentos.Ambito.ENLACE, null, ip, null, null);
        long usuarioId = correoCuentas.recuperarPorCorreo(s, ip);
        // La transacción ya terminó: ahora sí se cierran todas las sesiones de la cuenta.
        sesiones.invalidarTodas(usuarioId);
        return new Respuestas.Siguiente(RUTA_LOGIN);
    }

    /** Confirma el correo con el token del enlace. */
    @PostMapping("/verificar")
    public Respuestas.Ok verificar(@RequestBody Solicitudes.Token cuerpo, HttpServletRequest peticion) {
        Solicitudes.Token s = Validador.token(Objects.requireNonNullElse(cuerpo, new Solicitudes.Token(null)));
        String ip = ServicioAuditoria.ipDe(peticion);
        reservar(LimiteIntentos.Ambito.ENLACE, null, ip, null, null);
        correoCuentas.verificar(s.token(), ip);
        return new Respuestas.Ok(true);
    }

    // ------------------------------------------------------------ con sesión

    @GetMapping("/yo")
    public Respuestas.Yo yo(HttpServletRequest peticion) {
        CuentaActual c = cuentaDe(peticion);
        return new Respuestas.Yo(c.id(), c.nombre(), c.email(), c.institucion(), c.cargo(), c.rol(),
                c.permisos().stream().sorted().toList(), c.suscripcion(), c.emailVerificado(), c.suspendida());
    }

    /** Reenvía el enlace de confirmación al correo actual. Cada reenvío cuenta para el límite de la cuenta. */
    @PostMapping("/verificar/reenviar")
    @Permiso(Permisos.CUENTA_VER)
    public Respuestas.Ok reenviarVerificacion(HttpServletRequest peticion) {
        CuentaActual cuenta = cuentaDe(peticion);
        reservarCuenta(cuenta, ServicioAuditoria.ipDe(peticion));
        correoCuentas.reenviarVerificacion(cuenta.id());
        return new Respuestas.Ok(true);
    }

    /** Corrige el correo de la cuenta (exige la contraseña actual) y envía la confirmación al nuevo. */
    @PostMapping("/correo")
    @Permiso(Permisos.CUENTA_VER)
    public Respuestas.Ok cambiarCorreo(@RequestBody Solicitudes.CambioCorreo cuerpo, HttpServletRequest peticion) {
        Solicitudes.CambioCorreo s = Validador.cambioCorreo(
                Objects.requireNonNullElse(cuerpo, new Solicitudes.CambioCorreo(null, null, null)));
        CuentaActual cuenta = cuentaDe(peticion);
        String ip = ServicioAuditoria.ipDe(peticion);
        LimiteIntentos.Reserva reserva = reservarCuenta(cuenta, ip);
        try {
            correoCuentas.cambiarCorreo(cuenta.id(), s, ip);
        } catch (ErrorNegocio fallo) {
            throw fallo;
        } catch (RuntimeException interno) {
            reserva.liberar();
            throw interno;
        }
        reserva.exito();
        return new Respuestas.Ok(true);
    }

    @PostMapping("/perfil")
    @Permiso(Permisos.CUENTA_VER)
    public Respuestas.Ok perfil(@RequestBody Solicitudes.Perfil cuerpo, HttpServletRequest peticion) {
        Solicitudes.Perfil s = Validador.perfil(
                Objects.requireNonNullElse(cuerpo, new Solicitudes.Perfil(null, null, null)));
        cuentas.actualizarPerfil(cuentaDe(peticion).id(), s);
        return new Respuestas.Ok(true);
    }

    @PostMapping("/password")
    @Permiso(Permisos.CUENTA_VER)
    public Respuestas.Ok password(@RequestBody Solicitudes.Password cuerpo,
                                  HttpServletRequest peticion, HttpServletResponse respuesta) {
        Solicitudes.Password s = Validador.password(
                Objects.requireNonNullElse(cuerpo, new Solicitudes.Password(null, null, null)));
        CuentaActual cuenta = cuentaDe(peticion);
        LlaveAbierta dek = llaveDe(peticion);
        String ip = ServicioAuditoria.ipDe(peticion);
        LimiteIntentos.Reserva reserva = reservarCuenta(cuenta, ip);
        int version;
        try {
            version = cuentas.cambiarPassword(cuenta.id(), dek, s, ip);
        } catch (ErrorNegocio fallo) {
            throw fallo;
        } catch (RuntimeException interno) {
            reserva.liberar();
            throw interno;
        }
        reserva.exito();
        // Ya hay commit: esta sesión adopta la versión nueva y las demás se cierran.
        autenticar.actualizarVersion(peticion, respuesta, cuenta.id(), version);
        sesiones.invalidarOtras(cuenta.id(), peticion.getSession(false));
        return new Respuestas.Ok(true);
    }

    @PostMapping("/codigo")
    @Permiso(Permisos.CUENTA_VER)
    public Respuestas.SoloCodigo codigo(@RequestBody Solicitudes.Codigo cuerpo, HttpServletRequest peticion) {
        Solicitudes.Codigo s = Validador.codigo(Objects.requireNonNullElse(cuerpo, new Solicitudes.Codigo(null)));
        CuentaActual cuenta = cuentaDe(peticion);
        LlaveAbierta dek = llaveDe(peticion);
        String ip = ServicioAuditoria.ipDe(peticion);
        LimiteIntentos.Reserva reserva = reservarCuenta(cuenta, ip);
        String codigo;
        try {
            codigo = cuentas.emitirCodigo(cuenta.id(), dek, s.actual(), ip);
        } catch (ErrorNegocio fallo) {
            throw fallo;
        } catch (RuntimeException interno) {
            reserva.liberar();
            throw interno;
        }
        reserva.exito();
        return new Respuestas.SoloCodigo(codigo);
    }

    // ------------------------------------------------------------ apoyo

    /**
     * Cuentas anteriores a la recuperación por correo: crea el respaldo de la DEK al iniciar sesión.
     * Un fallo aquí no impide entrar (la recuperación por correo quedaría sin disponible hasta el
     * próximo inicio de sesión); solo se anota la clase de la excepción.
     */
    private void asegurarRespaldo(long usuarioId, LlaveAbierta dek) {
        try {
            cuentas.asegurarRespaldo(usuarioId, dek);
        } catch (RuntimeException e) {
            log.error("No se pudo crear el respaldo de la llave: {}", e.getClass().getName());
        }
    }

    /** Reserva un intento o responde 429 y deja el evento {@code login.bloqueado}. */
    private LimiteIntentos.Reserva reservar(LimiteIntentos.Ambito ambito, String sujeto, String ip,
                                            String email, Long usuarioId) {
        LimiteIntentos.Reserva reserva = limite.reservar(ambito, sujeto, ip);
        if (!reserva.permitida()) {
            auditoria.registrar(TipoEvento.LOGIN_BLOQUEADO, usuarioId, email, ip,
                    "Límite de intentos superado: " + ambito.name().toLowerCase(Locale.ROOT));
            throw new ErrorNegocio(HttpStatus.TOO_MANY_REQUESTS, MENSAJE_LIMITE);
        }
        return reserva;
    }

    private LimiteIntentos.Reserva reservarCuenta(CuentaActual cuenta, String ip) {
        return reservar(LimiteIntentos.Ambito.CUENTA, "usuario:" + cuenta.id(), ip, cuenta.email(), cuenta.id());
    }
}
