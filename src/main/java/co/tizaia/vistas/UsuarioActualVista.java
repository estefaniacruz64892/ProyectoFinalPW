package co.tizaia.vistas;

import java.util.Optional;

/** Puerta hacia el usuario autenticado de la peticion en curso (vacio si es anonima). */
public interface UsuarioActualVista {

    Optional<UsuarioVista> actual();
}
