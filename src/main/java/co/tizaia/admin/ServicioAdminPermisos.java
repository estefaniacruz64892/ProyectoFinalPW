package co.tizaia.admin;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.usuarios.Permisos;
import co.tizaia.usuarios.Roles;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reemplaza filas de la matriz {@code rol_permiso}. Los roles ausentes no se tocan. El rol admin
 * conserva siempre {@code admin.*} y {@code cuenta.ver} (para que nadie quede fuera de su propia
 * configuración). Todo se valida ANTES de abrir la transacción: un 400 no cambia nada.
 */
@Service
public class ServicioAdminPermisos {

    static final int MAX_DETALLE = 480;
    private static final String MENSAJE_INVALIDO = "La matriz de permisos no es válida.";

    private final JdbcClient jdbc;
    private final ServicioAuditoria auditoria;

    public ServicioAdminPermisos(JdbcClient jdbc, ServicioAuditoria auditoria) {
        this.jdbc = jdbc;
        this.auditoria = auditoria;
    }

    /** Valida y aplica la matriz; devuelve si hubo cambios. */
    @Transactional
    public boolean guardar(Map<String, Object> cuerpo, long adminId, String adminEmail, String ip) {
        Map<String, Set<String>> nueva = validar(cuerpo);
        return aplicar(nueva, adminId, adminEmail, ip);
    }

    static Map<String, Set<String>> validar(Map<String, Object> cuerpo) {
        for (String clave : cuerpo.keySet()) {
            if (!"matriz".equals(clave)) {
                throw invalido("matriz", "Solo se admite el campo matriz.");
            }
        }
        if (!(cuerpo.get("matriz") instanceof Map<?, ?> matriz)) {
            throw invalido("matriz", "La matriz es obligatoria.");
        }
        Map<String, Set<String>> resultado = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entrada : matriz.entrySet()) {
            if (!(entrada.getKey() instanceof String rol) || !Roles.EFECTIVOS.contains(rol)) {
                throw invalido("matriz", "Rol desconocido.");
            }
            if (!(entrada.getValue() instanceof List<?> lista)) {
                throw invalido("matriz", "Los permisos de un rol deben ser una lista.");
            }
            Set<String> permisos = new LinkedHashSet<>();
            for (Object elemento : lista) {
                if (!(elemento instanceof String permiso) || !Permisos.existe(permiso)) {
                    throw invalido("matriz", "Permiso desconocido.");
                }
                if (!permisos.add(permiso)) {
                    throw invalido("matriz", "Permiso repetido.");
                }
                if (Permisos.esDeAdmin(permiso) && !Roles.ADMIN.equals(rol)) {
                    throw invalido("matriz", "Los permisos de administración solo pueden ser del rol admin.");
                }
            }
            if (Roles.ADMIN.equals(rol)) {
                permisos.add(Permisos.CUENTA_VER);
                for (String codigo : Permisos.catalogo().keySet()) {
                    if (Permisos.esDeAdmin(codigo)) {
                        permisos.add(codigo);
                    }
                }
            }
            resultado.put(rol, permisos);
        }
        return resultado;
    }

    private static ErrorNegocio invalido(String campo, String mensaje) {
        return new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_INVALIDO, Map.of(campo, mensaje));
    }

    /** Serializa los PUT con un bloqueo de tabla; lee, calcula las diferencias y escribe solo ellas. */
    private boolean aplicar(Map<String, Set<String>> nueva, long adminId, String adminEmail, String ip) {
        if (nueva.isEmpty()) {
            return false;
        }
        jdbc.sql("LOCK TABLE rol_permiso IN SHARE ROW EXCLUSIVE MODE").update();
        List<String> altas = new ArrayList<>();
        List<String> bajas = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entrada : nueva.entrySet()) {
            String rol = entrada.getKey();
            Set<String> actuales = new HashSet<>(jdbc.sql("SELECT permiso FROM rol_permiso WHERE rol = :rol")
                    .param("rol", rol).query(String.class).list());
            for (String permiso : entrada.getValue()) {
                if (!actuales.contains(permiso)) {
                    jdbc.sql("INSERT INTO rol_permiso (rol, permiso) VALUES (:rol, :permiso)")
                            .param("rol", rol).param("permiso", permiso).update();
                    altas.add(rol + ":" + permiso);
                }
            }
            for (String permiso : actuales) {
                if (!entrada.getValue().contains(permiso)) {
                    jdbc.sql("DELETE FROM rol_permiso WHERE rol = :rol AND permiso = :permiso")
                            .param("rol", rol).param("permiso", permiso).update();
                    bajas.add(rol + ":" + permiso);
                }
            }
        }
        if (altas.isEmpty() && bajas.isEmpty()) {
            return false;
        }
        auditoria.registrar(TipoEvento.PERMISOS_CAMBIADOS, adminId, adminEmail, ip, detalle(altas, bajas));
        return true;
    }

    static String detalle(List<String> altas, List<String> bajas) {
        String texto = "altas=[" + String.join(",", altas) + "] bajas=[" + String.join(",", bajas) + "]";
        return texto.length() <= MAX_DETALLE ? texto : texto.substring(0, MAX_DETALLE - 1) + "…";
    }
}
