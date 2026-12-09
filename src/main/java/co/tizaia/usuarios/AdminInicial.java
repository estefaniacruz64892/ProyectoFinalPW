package co.tizaia.usuarios;

import co.tizaia.config.PropiedadesTiza;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Crea el administrador inicial al arrancar (contrato técnico, sección 5): solo si están
 * {@code tiza.admin.email} y {@code tiza.admin.password} y no existe ningún admin. La contraseña
 * cumple la misma regla que en el registro; si no la cumple (o el correo no es válido) se avisa en
 * el log SIN el valor y no se crea nada. Tiene DEK y no tiene código de recuperación.
 *
 * <p>Si el correo ya pertenece a una cuenta que no es admin, no se toca esa cuenta.
 */
@Component
public class AdminInicial implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInicial.class);

    private final PropiedadesTiza propiedades;
    private final RepositorioUsuarios usuarios;
    private final ServicioCuentas cuentas;

    public AdminInicial(PropiedadesTiza propiedades, RepositorioUsuarios usuarios, ServicioCuentas cuentas) {
        this.propiedades = propiedades;
        this.usuarios = usuarios;
        this.cuentas = cuentas;
    }

    @Override
    public void run(ApplicationArguments argumentos) {
        crearSiHaceFalta();
    }

    /** Devuelve {@code true} si creó el administrador. Nunca lanza: un fallo no debe impedir el arranque. */
    boolean crearSiHaceFalta() {
        PropiedadesTiza.Admin admin = propiedades.admin();
        if (!admin.configurado()) {
            return false;
        }
        try {
            if (usuarios.existsByRol(Roles.ADMIN)) {
                return false;
            }
            Optional<String> email = Validador.emailNormalizado(admin.email());
            if (email.isEmpty()) {
                log.warn("TIZA_ADMIN_EMAIL no es un correo válido: no se crea el administrador inicial.");
                return false;
            }
            String error = Validador.errorPassword(admin.password());
            if (error != null) {
                log.warn("TIZA_ADMIN_PASSWORD no cumple la regla de contraseñas ({}): no se crea el administrador inicial.",
                        error);
                return false;
            }
            if (!cuentas.crearAdmin(email.get(), admin.password())) {
                log.warn("El correo de TIZA_ADMIN_EMAIL ya pertenece a una cuenta que no es admin: no se crea el administrador inicial.");
                return false;
            }
            log.info("Administrador inicial creado.");
            return true;
        } catch (RuntimeException e) {
            // Solo la clase: el mensaje podría incluir datos de la cuenta.
            log.warn("No se pudo crear el administrador inicial: {}", e.getClass().getName());
            return false;
        }
    }
}
