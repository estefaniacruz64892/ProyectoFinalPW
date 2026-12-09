package co.tizaia.auditoria;

/** Tipos de evento de auditoría (contrato técnico, sección 7). */
public final class TipoEvento {

    public static final String REGISTRO = "registro";
    public static final String LOGIN_OK = "login.ok";
    public static final String LOGIN_FALLIDO = "login.fallido";
    public static final String LOGIN_BLOQUEADO = "login.bloqueado";
    public static final String LOGOUT = "logout";
    public static final String ACCESO_DENEGADO = "acceso.denegado";
    public static final String PASSWORD_CAMBIADA = "password.cambiada";
    public static final String RECUPERACION_OK = "recuperacion.ok";
    public static final String RECUPERACION_FALLIDA = "recuperacion.fallida";
    public static final String RECUPERACION_SOLICITADA = "recuperacion.solicitada";
    public static final String CORREO_VERIFICADO = "correo.verificado";
    public static final String CORREO_CAMBIADO = "correo.cambiado";
    public static final String CORREO_FALLIDO = "correo.fallido";
    public static final String CODIGO_EMITIDO = "codigo.emitido";
    public static final String USUARIO_ESTADO = "usuario.estado";
    public static final String PERMISOS_CAMBIADOS = "permisos.cambiados";
    public static final String PLAN_CAMBIADO = "plan.cambiado";
    public static final String SUSCRIPCION_ACTIVADA = "suscripcion.activada";
    public static final String SUSCRIPCION_CANCELADA = "suscripcion.cancelada";
    /** Solo perfil demo: vencimiento forzado para demostrar el impago. */
    public static final String SUSCRIPCION_VENCIDA_DEMO = "suscripcion.vencida.demo";
    public static final String PAGO_CREADO = "pago.creado";
    public static final String PAGO_APROBADO = "pago.aprobado";
    public static final String PAGO_RECHAZADO = "pago.rechazado";
    public static final String PAGO_INCONSISTENTE = "pago.inconsistente";
    public static final String WEBHOOK_RECHAZADO = "webhook.rechazado";

    private TipoEvento() {
    }
}
