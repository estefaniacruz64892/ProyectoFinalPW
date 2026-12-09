package co.tizaia.admin;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.usuarios.RepositorioUsuarios;
import co.tizaia.usuarios.Roles;
import co.tizaia.usuarios.SesionesActivas;
import co.tizaia.usuarios.Usuario;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Suspende y reactiva cuentas. Es lo único que el admin puede cambiar de un usuario. */
@Service
public class ServicioAdminUsuarios {

    static final String MENSAJE_PROPIA = "No puedes suspender tu propia cuenta.";
    static final String MENSAJE_OTRO_ADMIN = "No se puede cambiar el estado de otro administrador.";
    static final String MENSAJE_NO_EXISTE = "Usuario no encontrado.";

    private final RepositorioUsuarios usuarios;
    private final SesionesActivas sesiones;
    private final ServicioAuditoria auditoria;

    public ServicioAdminUsuarios(RepositorioUsuarios usuarios, SesionesActivas sesiones,
                                 ServicioAuditoria auditoria) {
        this.usuarios = usuarios;
        this.sesiones = sesiones;
        this.auditoria = auditoria;
    }

    /**
     * Cambia el estado del usuario. Bloquea su fila; si no cambia nada, no hay efecto ni evento.
     * Al cambiar, sube {@code version_seguridad}, audita tras el commit y, si suspende, cierra
     * todas sus sesiones también tras el commit.
     */
    @Transactional
    public void cambiarEstado(long id, Map<String, Object> cuerpo, long adminId, String adminEmail, String ip) {
        String estado = estadoDe(cuerpo);
        if (id == adminId) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, MENSAJE_PROPIA);
        }
        Usuario usuario = usuarios.findByIdParaActualizar(id)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.NOT_FOUND, MENSAJE_NO_EXISTE));
        if (Roles.ADMIN.equals(usuario.getRol())) {
            throw new ErrorNegocio(HttpStatus.CONFLICT, MENSAJE_OTRO_ADMIN);
        }
        if (estado.equals(usuario.getEstado())) {
            return;
        }
        usuario.cambiarEstado(estado);
        usuarios.saveAndFlush(usuario);
        auditoria.registrar(TipoEvento.USUARIO_ESTADO, adminId, adminEmail, ip,
                "usuario=" + id + " estado=" + estado);
        if (Roles.ESTADO_SUSPENDIDO.equals(estado)) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sesiones.invalidarTodas(id);
                }
            });
        }
    }

    private static String estadoDe(Map<String, Object> cuerpo) {
        for (String clave : cuerpo.keySet()) {
            if (!"estado".equals(clave)) {
                throw new ErrorNegocio(HttpStatus.BAD_REQUEST, "Solo se admite el campo estado.",
                        Map.of(clave, "Campo no admitido."));
            }
        }
        if (cuerpo.get("estado") instanceof String s
                && (Roles.ESTADO_ACTIVO.equals(s) || Roles.ESTADO_SUSPENDIDO.equals(s))) {
            return s;
        }
        throw new ErrorNegocio(HttpStatus.BAD_REQUEST, "Revisa los datos enviados.",
                Map.of("estado", "El estado debe ser activo o suspendido."));
    }
}
