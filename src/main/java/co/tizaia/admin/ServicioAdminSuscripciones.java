package co.tizaia.admin;

import co.tizaia.config.ErrorNegocio;
import co.tizaia.suscripciones.ServicioSuscripciones;
import co.tizaia.suscripciones.Suscripcion;
import co.tizaia.usuarios.RepositorioUsuarios;
import co.tizaia.usuarios.Roles;
import co.tizaia.usuarios.Usuario;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Activación y cancelación manual de planes (transferencia, convenio, cortesía). Valida la petición
 * y delega en {@link ServicioSuscripciones}, que es la misma lógica que usa el pago aprobado.
 * El rol efectivo se calcula en cada petición a partir de la suscripción vigente, así que no hay
 * sesión que actualizar.
 */
@Service
public class ServicioAdminSuscripciones {

    static final int MAX_NOTA = 200;
    static final String MENSAJE_INVALIDO = "Revisa los datos enviados.";
    private static final Set<String> CAMPOS = Set.of("plan", "meses", "nota");

    private final RepositorioUsuarios usuarios;
    private final ServicioSuscripciones suscripciones;

    public ServicioAdminSuscripciones(RepositorioUsuarios usuarios, ServicioSuscripciones suscripciones) {
        this.usuarios = usuarios;
        this.suscripciones = suscripciones;
    }

    @Transactional
    public Salidas.SuscripcionAdmin activar(long id, Map<String, Object> cuerpo, long adminId, String ip) {
        Map<String, String> errores = new LinkedHashMap<>();
        for (String clave : cuerpo.keySet()) {
            if (!CAMPOS.contains(clave)) {
                errores.put(clave, "Campo no admitido.");
            }
        }
        String plan = cuerpo.get("plan") instanceof String s && !s.isBlank() && s.length() <= 32 ? s.strip() : null;
        if (plan == null) {
            errores.put("plan", "Indica el plan.");
        }
        int meses = 0;
        if (cuerpo.get("meses") instanceof Integer m && m >= 1 && m <= ServicioSuscripciones.MAX_MESES_MANUAL) {
            meses = m;
        } else {
            errores.put("meses", "Los meses deben ser un entero entre 1 y " + ServicioSuscripciones.MAX_MESES_MANUAL + ".");
        }
        String nota = nota(cuerpo, errores);
        if (!errores.isEmpty()) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_INVALIDO, errores);
        }
        verificarCuenta(id, true);
        String origen = "Activación manual por admin " + adminId + ": plan " + plan + ", " + meses
                + (meses == 1 ? " mes" : " meses") + (nota == null ? "" : "; nota=" + nota);
        Suscripcion resultado = suscripciones.activarManual(id, plan, meses, ip, origen);
        return new Salidas.SuscripcionAdmin(resultado.getPlanCodigo(), resultado.getVenceEn());
    }

    @Transactional
    public void cancelar(long id, long adminId, String ip) {
        verificarCuenta(id, false);
        suscripciones.cancelarManual(id, ip, "Cancelación manual por admin " + adminId);
    }

    /** El usuario existe, no es administrador (ya tiene todo el acceso) y, al activar, no está suspendido. */
    private void verificarCuenta(long id, boolean exigirActiva) {
        Usuario usuario = usuarios.findByIdParaActualizar(id)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.NOT_FOUND, ServicioAdminUsuarios.MENSAJE_NO_EXISTE));
        if (Roles.ADMIN.equals(usuario.getRol())) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, "Las cuentas de administrador no necesitan un plan.");
        }
        if (exigirActiva && !Roles.ESTADO_ACTIVO.equals(usuario.getEstado())) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, "La cuenta está suspendida: reactívala antes de cambiar su plan.");
        }
    }

    /** Nota opcional de hasta 200 caracteres sin controles; {@code null} si no viene o queda vacía. */
    private static String nota(Map<String, Object> cuerpo, Map<String, String> errores) {
        Object valor = cuerpo.get("nota");
        if (valor == null) {
            return null;
        }
        if (valor instanceof String s) {
            String limpia = s.strip();
            if (limpia.length() <= MAX_NOTA && limpia.chars().noneMatch(Character::isISOControl)) {
                return limpia.isEmpty() ? null : limpia;
            }
        }
        errores.put("nota", "La nota debe tener máximo " + MAX_NOTA + " caracteres y ser texto.");
        return null;
    }
}
