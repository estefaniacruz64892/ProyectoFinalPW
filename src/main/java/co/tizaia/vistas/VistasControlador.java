package co.tizaia.vistas;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.PropiedadesTiza;
import co.tizaia.pagos.RetornoPagos;
import co.tizaia.usuarios.CuentaActual;
import co.tizaia.usuarios.Permisos;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Vistas Thymeleaf. Las privadas redirigen a {@code /login?siguiente=} si no hay usuario y,
 * si falta el permiso de la vista (contrato, seccion 3), responden 403 con la plantilla {@code error}.
 */
@Controller
public class VistasControlador {

    private static final Pattern PLAN = Pattern.compile("^[a-z0-9_-]{1,32}$");
    private static final int LARGO_MAXIMO_RUTA = 512;

    private final UsuarioActualVista usuarioActual;
    private final CatalogoPlanesVista catalogo;
    private final PropiedadesTiza propiedades;
    private final ServicioAuditoria auditoria;
    private final RetornoPagos retorno;

    public VistasControlador(UsuarioActualVista usuarioActual, CatalogoPlanesVista catalogo,
            PropiedadesTiza propiedades, ServicioAuditoria auditoria, RetornoPagos retorno) {
        this.usuarioActual = usuarioActual;
        this.catalogo = catalogo;
        this.propiedades = propiedades;
        this.auditoria = auditoria;
        this.retorno = retorno;
    }

    // ------------------------------------------------------------ publicas

    @GetMapping("/")
    public String landing(Model modelo) {
        return publica(modelo, "landing");
    }

    @GetMapping("/login")
    public String login(@RequestParam(name = "siguiente", required = false) String siguiente, Model modelo) {
        if (usuarioActual.actual().isPresent()) {
            return "redirect:/app";
        }
        modelo.addAttribute("siguiente", rutaSegura(siguiente).orElse(""));
        return publica(modelo, "login");
    }

    @GetMapping("/registro")
    public String registro(@RequestParam(name = "plan", required = false) String plan, Model modelo) {
        if (usuarioActual.actual().isPresent()) {
            return "redirect:/app";
        }
        modelo.addAttribute("plan", plan != null && PLAN.matcher(plan).matches() ? plan : "");
        return publica(modelo, "registro");
    }

    @GetMapping("/recuperar")
    public String recuperar(Model modelo) {
        return publica(modelo, "recuperar");
    }

    /** Enlace del correo de confirmación: el token viaja en el fragmento y lo lee el JavaScript. */
    @GetMapping("/verificar")
    public String verificar(Model modelo) {
        return publica(modelo, "verificar");
    }

    /** Enlace del correo de recuperación: formulario de contraseña nueva. */
    @GetMapping("/recuperar/nueva")
    public String recuperarNueva(Model modelo) {
        return publica(modelo, "recuperar_nueva");
    }

    @GetMapping("/planes")
    public String planes(Model modelo) {
        usuarioActual.actual().ifPresent(u -> modelo.addAttribute("usuario", u));
        modelo.addAttribute("planes", catalogo.planes());
        return publica(modelo, "planes");
    }

    @GetMapping("/terminos")
    public String terminos(Model modelo) {
        modelo.addAttribute("doc", "terminos");
        return publica(modelo, "legal");
    }

    @GetMapping("/privacidad")
    public String privacidad(Model modelo) {
        modelo.addAttribute("doc", "privacidad");
        return publica(modelo, "legal");
    }

    // ------------------------------------------------------------ privadas

    @GetMapping("/app")
    public String app(HttpServletRequest peticion, HttpServletResponse respuesta, Model modelo) {
        return privada(peticion, respuesta, modelo, "app", "app", Permisos.HISTORIAL_VER);
    }

    @GetMapping("/historial")
    public String historial(HttpServletRequest peticion, HttpServletResponse respuesta, Model modelo) {
        return privada(peticion, respuesta, modelo, "historial", "historial", Permisos.HISTORIAL_VER);
    }

    @GetMapping("/configuracion")
    public String configuracion(HttpServletRequest peticion, HttpServletResponse respuesta, Model modelo) {
        return privada(peticion, respuesta, modelo, "configuracion", "configuracion", Permisos.CUENTA_VER);
    }

    @GetMapping("/admin")
    public String admin(HttpServletRequest peticion, HttpServletResponse respuesta, Model modelo) {
        return privada(peticion, respuesta, modelo, "admin", "admin", Permisos.ADMIN_RESUMEN);
    }

    /**
     * Retorno desde la pasarela: exige sesión, consulta la transacción y confirma el pago con el
     * usuario como dueño exigido. Sin {@code id} ofrece el formulario para escribirlo.
     */
    @GetMapping("/pagos/resultado")
    public String resultadoPago(HttpServletRequest peticion,
            @RequestParam(name = "id", required = false) String id, Model modelo) {
        Optional<UsuarioVista> usuario = usuarioActual.actual();
        if (usuario.isEmpty()) {
            return redirigirALogin(peticion);
        }
        modelo.addAttribute("usuario", usuario.get());
        RetornoPagos.Resultado resultado;
        if (id == null || id.isBlank()) {
            resultado = new RetornoPagos.Resultado(RetornoPagos.SIN_ID, null, null, null);
        } else {
            CuentaActual cuenta = CuentaActual.desde(peticion);
            if (cuenta == null) {
                return redirigirALogin(peticion);
            }
            resultado = retorno.resolver(cuenta.id(), ServicioAuditoria.ipDe(peticion), id);
        }
        modelo.addAttribute("estado", resultado.estado());
        modelo.addAttribute("planNombre", resultado.planNombre());
        modelo.addAttribute("referencia", resultado.referencia());
        modelo.addAttribute("aviso", resultado.aviso());
        return publica(modelo, "resultado_pago");
    }

    // ------------------------------------------------------------ apoyo

    private String publica(Model modelo, String vista) {
        if (propiedades.contacto() != null && !propiedades.contacto().isBlank()) {
            modelo.addAttribute("contacto", propiedades.contacto().trim());
        }
        return vista;
    }

    private String privada(HttpServletRequest peticion, HttpServletResponse respuesta, Model modelo, String vista,
            String seccion, String permiso) {
        Optional<UsuarioVista> usuario = usuarioActual.actual();
        if (usuario.isEmpty()) {
            return redirigirALogin(peticion);
        }
        if (!usuario.get().tiene(permiso)) {
            return denegada(peticion, respuesta, modelo, permiso);
        }
        modelo.addAttribute("usuario", usuario.get());
        modelo.addAttribute("seccion", seccion);
        return publica(modelo, vista);
    }

    /** 403 con la plantilla de error y el evento {@code acceso.denegado}. */
    private String denegada(HttpServletRequest peticion, HttpServletResponse respuesta, Model modelo,
            String permiso) {
        CuentaActual cuenta = CuentaActual.desde(peticion);
        auditoria.registrar(TipoEvento.ACCESO_DENEGADO, cuenta == null ? null : cuenta.id(),
                cuenta == null ? null : cuenta.email(), ServicioAuditoria.ipDe(peticion),
                "Permiso faltante: " + permiso + " en GET " + peticion.getRequestURI());
        respuesta.setStatus(HttpServletResponse.SC_FORBIDDEN);
        modelo.addAttribute("codigo", HttpServletResponse.SC_FORBIDDEN);
        return publica(modelo, "error");
    }

    private static String redirigirALogin(HttpServletRequest peticion) {
        String destino = peticion.getRequestURI();
        if (peticion.getQueryString() != null) {
            destino += "?" + peticion.getQueryString();
        }
        // Codificacion completa: la ruta y su query viajan como un unico valor del parametro.
        return "redirect:/login?siguiente=" + URLEncoder.encode(destino, StandardCharsets.UTF_8);
    }

    /**
     * Solo rutas internas: empiezan por una barra y no por doble barra ni barra
     * invertida, sin barras invertidas ni caracteres de control (evita
     * redirecciones abiertas).
     */
    static Optional<String> rutaSegura(String ruta) {
        if (ruta == null || ruta.isEmpty() || ruta.length() > LARGO_MAXIMO_RUTA
                || !ruta.startsWith("/") || ruta.startsWith("//") || ruta.startsWith("/\\")) {
            return Optional.empty();
        }
        for (int i = 0; i < ruta.length(); i++) {
            char c = ruta.charAt(i);
            if (c == '\\' || Character.isISOControl(c)) {
                return Optional.empty();
            }
        }
        return Optional.of(ruta);
    }
}
