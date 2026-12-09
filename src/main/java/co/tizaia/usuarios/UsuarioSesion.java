package co.tizaia.usuarios;

/**
 * Principal guardado en la sesión: solo identidad y versión de seguridad. El resto (estado,
 * rol, permisos) se vuelve a leer de la base en cada petición.
 */
public record UsuarioSesion(long id, int versionSeguridad) {
}
