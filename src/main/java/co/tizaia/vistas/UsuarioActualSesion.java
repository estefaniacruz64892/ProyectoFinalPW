package co.tizaia.vistas;

import co.tizaia.usuarios.CuentaActual;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Usuario de la peticion en curso: lo que {@code FiltroCuenta} ya valido y calculo
 * (rol efectivo y permisos), sin volver a consultar la base. Vacio si la peticion es anonima.
 */
@Component
class UsuarioActualSesion implements UsuarioActualVista {

    @Override
    public Optional<UsuarioVista> actual() {
        RequestAttributes peticion = RequestContextHolder.getRequestAttributes();
        if (peticion == null) {
            return Optional.empty();
        }
        if (peticion.getAttribute(CuentaActual.ATRIBUTO, RequestAttributes.SCOPE_REQUEST) instanceof CuentaActual c) {
            return Optional.of(new UsuarioVista(c.nombre(), c.email(), c.institucion(), c.cargo(), c.rol(),
                    c.creado(), c.permisos()));
        }
        return Optional.empty();
    }
}
