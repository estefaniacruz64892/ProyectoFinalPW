package co.tizaia.usuarios;

import java.util.Set;
import java.util.TreeSet;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Lee la matriz {@code rol_permiso}. */
@Repository
public class RepositorioRolPermiso {

    private final JdbcClient jdbc;

    public RepositorioRolPermiso(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Permisos del rol, ordenados; solo códigos del catálogo. */
    public Set<String> permisosDe(String rol) {
        Set<String> permisos = new TreeSet<>();
        for (String permiso : jdbc.sql("SELECT permiso FROM rol_permiso WHERE rol = :rol")
                .param("rol", rol)
                .query(String.class)
                .list()) {
            if (Permisos.existe(permiso)) {
                permisos.add(permiso);
            }
        }
        return permisos;
    }
}
