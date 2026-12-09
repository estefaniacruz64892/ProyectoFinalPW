package co.tizaia.admin;

import co.tizaia.auditoria.ServicioAuditoria;
import co.tizaia.auditoria.TipoEvento;
import co.tizaia.config.ErrorNegocio;
import co.tizaia.suscripciones.Plan;
import co.tizaia.suscripciones.RepositorioPlanes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Edita planes. Los campos presentes se validan y los ausentes no cambian; una clave presente con
 * valor nulo (por ejemplo un {@code NaN} de {@code parseInt}) es un error, no una ausencia. El
 * precio nuevo no toca los pagos ya creados: cada pago guarda su propio monto.
 */
@Service
public class ServicioAdminPlanes {

    static final long PRECIO_MAXIMO = 100_000_000L;
    private static final Set<String> CAMPOS = Set.of("nombre", "descripcion", "precio_cop", "activo");
    private static final String MENSAJE_INVALIDO = "Revisa los datos enviados.";

    private final RepositorioPlanes planes;
    private final ServicioAuditoria auditoria;

    public ServicioAdminPlanes(RepositorioPlanes planes, ServicioAuditoria auditoria) {
        this.planes = planes;
        this.auditoria = auditoria;
    }

    @Transactional
    public void cambiar(String codigo, Map<String, Object> cuerpo, long adminId, String adminEmail, String ip) {
        Map<String, String> errores = new LinkedHashMap<>();
        for (String clave : cuerpo.keySet()) {
            if (!CAMPOS.contains(clave)) {
                errores.put(clave, "Campo no admitido.");
            }
        }
        String nombre = texto(cuerpo, "nombre", 80, errores);
        String descripcion = texto(cuerpo, "descripcion", 400, errores);
        Long precio = precio(cuerpo, errores);
        Boolean activo = null;
        if (cuerpo.containsKey("activo")) {
            if (cuerpo.get("activo") instanceof Boolean b) {
                activo = b;
            } else {
                errores.put("activo", "Indica si el plan está activo.");
            }
        }
        if (!errores.isEmpty()) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_INVALIDO, errores);
        }
        Plan plan = planes.findByCodigoParaActualizar(codigo)
                .orElseThrow(() -> new ErrorNegocio(HttpStatus.NOT_FOUND, "Plan no encontrado."));

        String nombreFinal = nombre != null ? nombre : plan.getNombre();
        String descripcionFinal = descripcion != null ? descripcion : plan.getDescripcion();
        long precioFinal = precio != null ? precio : plan.getPrecioCop();
        boolean activoFinal = activo != null ? activo : plan.isActivo();
        if (activoFinal && precioFinal <= 0) {
            throw new ErrorNegocio(HttpStatus.BAD_REQUEST, MENSAJE_INVALIDO,
                    Map.of("precio_cop", "Un plan activo debe costar más de cero."));
        }

        List<String> cambios = new ArrayList<>();
        if (!nombreFinal.equals(plan.getNombre())) {
            cambios.add("nombre");
        }
        if (!descripcionFinal.equals(plan.getDescripcion())) {
            cambios.add("descripcion");
        }
        if (precioFinal != plan.getPrecioCop()) {
            cambios.add("precio_cop " + plan.getPrecioCop() + "->" + precioFinal);
        }
        if (activoFinal != plan.isActivo()) {
            cambios.add("activo " + plan.isActivo() + "->" + activoFinal);
        }
        if (cambios.isEmpty()) {
            return;
        }
        plan.actualizar(nombreFinal, descripcionFinal, precioFinal, activoFinal);
        planes.saveAndFlush(plan);
        auditoria.registrar(TipoEvento.PLAN_CAMBIADO, adminId, adminEmail, ip,
                "plan=" + codigo + " " + String.join(", ", cambios));
    }

    /** Texto de 1 a {@code maximo} caracteres sin controles; {@code null} si la clave no viene. */
    private static String texto(Map<String, Object> cuerpo, String clave, int maximo, Map<String, String> errores) {
        if (!cuerpo.containsKey(clave)) {
            return null;
        }
        if (cuerpo.get(clave) instanceof String s) {
            String limpio = s.strip();
            if (!limpio.isEmpty() && limpio.length() <= maximo && limpio.chars().noneMatch(Character::isISOControl)) {
                return limpio;
            }
        }
        errores.put(clave, "Debe tener entre 1 y " + maximo + " caracteres.");
        return null;
    }

    /** Entero entre 0 y 100.000.000; {@code null} si la clave no viene (o si es inválida, ya anotada). */
    private static Long precio(Map<String, Object> cuerpo, Map<String, String> errores) {
        if (!cuerpo.containsKey("precio_cop")) {
            return null;
        }
        if (cuerpo.get("precio_cop") instanceof Integer || cuerpo.get("precio_cop") instanceof Long) {
            long valor = ((Number) cuerpo.get("precio_cop")).longValue();
            if (valor >= 0 && valor <= PRECIO_MAXIMO) {
                return valor;
            }
        }
        errores.put("precio_cop", "El precio debe ser un entero entre 0 y 100.000.000.");
        return null;
    }
}
