package co.tizaia.admin;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Formas JSON de {@code /api/admin} (contrato técnico, sección 8). Nada de contenido de consultas,
 * llaves ni hashes: solo los campos que lee {@code admin.js}. Los nombres salen en snake_case.
 */
public final class Salidas {

    private Salidas() {
    }

    public record Resumen(long usuarios, long suscritos, long ingresosCop, long consultas,
                          @JsonProperty("alertas_24h") long alertas24h) {
    }

    public record UsuarioAdmin(long id, String nombre, String email, String institucion, String rol,
                               String estado, Instant suscripcionFin) {
    }

    public record Usuarios(List<UsuarioAdmin> usuarios) {
    }

    /** {@code matriz} sale como {rol: [permisos]}; las claves de Map no se transforman. */
    public record PermisosAdmin(List<String> roles, Map<String, String> permisos, Map<String, List<String>> matriz) {
    }

    public record PlanAdmin(String codigo, String nombre, String descripcion, long precioCop, boolean activo) {
    }

    public record Planes(List<PlanAdmin> planes) {
    }

    public record EventoAdmin(Instant creado, String tipo, Long usuarioId, String email, String ip, String detalle) {
    }

    public record Eventos(List<EventoAdmin> eventos) {
    }

    /** Resultado de activar o extender a mano: plan y nuevo vencimiento. */
    public record SuscripcionAdmin(String plan, Instant venceEn) {
    }

    public record Ok(boolean ok) {
        public static final Ok SI = new Ok(true);
    }
}
