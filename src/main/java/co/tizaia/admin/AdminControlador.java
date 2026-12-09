package co.tizaia.admin;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.usuarios.CuentaActual;
import co.tizaia.usuarios.Permiso;
import co.tizaia.usuarios.Permisos;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API del panel de administración (contrato técnico, sección 8). Cada endpoint exige su propio
 * permiso {@code admin.*}. Controlador fino: valida y delega. No hay endpoint para ver casos
 * ajenos ni para restablecer contraseñas, a propósito.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminControlador {

    private final ConsultasAdmin consultas;
    private final ServicioAdminUsuarios usuarios;
    private final ServicioAdminPermisos permisos;
    private final ServicioAdminPlanes planes;
    private final ServicioAdminSuscripciones suscripciones;

    public AdminControlador(ConsultasAdmin consultas, ServicioAdminUsuarios usuarios,
                            ServicioAdminPermisos permisos, ServicioAdminPlanes planes,
                            ServicioAdminSuscripciones suscripciones) {
        this.consultas = consultas;
        this.usuarios = usuarios;
        this.permisos = permisos;
        this.planes = planes;
        this.suscripciones = suscripciones;
    }

    @GetMapping("/resumen")
    @Permiso(Permisos.ADMIN_RESUMEN)
    public Salidas.Resumen resumen() {
        return consultas.resumen();
    }

    @GetMapping("/usuarios")
    @Permiso(Permisos.ADMIN_USUARIOS)
    public Salidas.Usuarios usuarios() {
        return consultas.usuarios();
    }

    @PatchMapping("/usuarios/{id}")
    @Permiso(Permisos.ADMIN_USUARIOS)
    public Salidas.Ok cambiarEstado(@PathVariable long id, @RequestBody Map<String, Object> cuerpo,
                                    HttpServletRequest peticion) {
        CuentaActual admin = actor(peticion);
        usuarios.cambiarEstado(id, cuerpo, admin.id(), admin.email(), ServicioAuditoria.ipDe(peticion));
        return Salidas.Ok.SI;
    }

    /** Activa o extiende a mano el plan de un usuario (pago fuera de la pasarela). */
    @PostMapping("/usuarios/{id}/suscripcion")
    @Permiso(Permisos.ADMIN_USUARIOS)
    public Salidas.SuscripcionAdmin activarPlan(@PathVariable long id, @RequestBody Map<String, Object> cuerpo,
                                                HttpServletRequest peticion) {
        CuentaActual admin = actor(peticion);
        return suscripciones.activar(id, cuerpo, admin.id(), ServicioAuditoria.ipDe(peticion));
    }

    /** Cancela la suscripción vigente de un usuario. */
    @DeleteMapping("/usuarios/{id}/suscripcion")
    @Permiso(Permisos.ADMIN_USUARIOS)
    public Salidas.Ok cancelarPlan(@PathVariable long id, HttpServletRequest peticion) {
        CuentaActual admin = actor(peticion);
        suscripciones.cancelar(id, admin.id(), ServicioAuditoria.ipDe(peticion));
        return Salidas.Ok.SI;
    }

    @GetMapping("/permisos")
    @Permiso(Permisos.ADMIN_PERMISOS)
    public Salidas.PermisosAdmin permisos() {
        return consultas.permisos();
    }

    @PutMapping("/permisos")
    @Permiso(Permisos.ADMIN_PERMISOS)
    public Salidas.Ok guardarPermisos(@RequestBody Map<String, Object> cuerpo, HttpServletRequest peticion) {
        CuentaActual admin = actor(peticion);
        permisos.guardar(cuerpo, admin.id(), admin.email(), ServicioAuditoria.ipDe(peticion));
        return Salidas.Ok.SI;
    }

    @GetMapping("/planes")
    @Permiso(Permisos.ADMIN_PLANES)
    public Salidas.Planes planes() {
        return consultas.planes();
    }

    @PatchMapping("/planes/{codigo}")
    @Permiso(Permisos.ADMIN_PLANES)
    public Salidas.Ok cambiarPlan(@PathVariable String codigo, @RequestBody Map<String, Object> cuerpo,
                                  HttpServletRequest peticion) {
        CuentaActual admin = actor(peticion);
        planes.cambiar(codigo, cuerpo, admin.id(), admin.email(), ServicioAuditoria.ipDe(peticion));
        return Salidas.Ok.SI;
    }

    @GetMapping("/eventos")
    @Permiso(Permisos.ADMIN_EVENTOS)
    public Salidas.Eventos eventos() {
        return consultas.eventos();
    }

    /** El filtro de cuenta ya la puso; si faltara, la petición no debió llegar aquí. */
    private static CuentaActual actor(HttpServletRequest peticion) {
        CuentaActual cuenta = CuentaActual.desde(peticion);
        if (cuenta == null) {
            throw new ErrorNegocio(HttpStatus.UNAUTHORIZED, "Debes iniciar sesión para continuar.");
        }
        return cuenta;
    }
}
