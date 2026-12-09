package co.tizaia.pagos;

import co.tizaia.suscripciones.Plan;
import co.tizaia.suscripciones.RepositorioPlanes;
import co.tizaia.usuarios.LimiteIntentos;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Retorno del usuario desde la pasarela ({@code GET /pagos/resultado?id=}). La URL sola nunca activa nada:
 * se consulta la transacción a la pasarela con la llave privada y se confirma exigiendo el dueño.
 *
 * <p>No es transaccional a propósito: la llamada de red no debe sostener una transacción ni un bloqueo.
 * La confirmación sí lo es ({@link ConfirmacionPagos}). Nunca lanza: cualquier fallo se muestra como
 * {@code pendiente}, para que la vista no se rompa y la página se actualice sola.
 */
@Service
public class RetornoPagos {

    /** Estados que entiende la plantilla {@code resultado_pago}. */
    public static final String SIN_ID = "sin_id";
    public static final String NO_ENCONTRADO = "no_encontrado";
    public static final String APROBADO = "aprobado";
    public static final String RECHAZADO = "rechazado";
    public static final String PENDIENTE = "pendiente";

    /**
     * @param estado      uno de los estados de la plantilla
     * @param planNombre  nombre del plan (solo {@code aprobado})
     * @param referencia  referencia del pago (solo {@code aprobado})
     * @param aviso       texto informativo para {@code sin_id}; puede ser {@code null}
     */
    public record Resultado(String estado, String planNombre, String referencia, String aviso) {

        static Resultado de(String estado) {
            return new Resultado(estado, null, null, null);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(RetornoPagos.class);

    static final String AVISO_SIN_CONFIGURAR = "Los pagos no están configurados en este equipo.";

    private final PasarelaPago pasarela;
    private final ConfirmacionPagos confirmacion;
    private final RepositorioPagos pagos;
    private final RepositorioPlanes planes;
    private final LimiteIntentos limite;

    public RetornoPagos(PasarelaPago pasarela, ConfirmacionPagos confirmacion, RepositorioPagos pagos,
                        RepositorioPlanes planes, LimiteIntentos limite) {
        this.pasarela = pasarela;
        this.confirmacion = confirmacion;
        this.pagos = pagos;
        this.planes = planes;
        this.limite = limite;
    }

    public Resultado resolver(long usuarioId, String ip, String idCrudo) {
        try {
            String id = idCrudo == null ? "" : idCrudo.trim();
            if (id.isEmpty()) {
                return Resultado.de(SIN_ID);
            }
            if (!WompiPasarela.ID.matcher(id).matches()) {
                return Resultado.de(NO_ENCONTRADO);
            }
            // Ya aprobado aquí con esa transacción y de este usuario: no hace falta la red.
            Optional<Pago> local = pagos.findByTransaccionAndUsuarioIdAndEstado(id, usuarioId, Pago.APROBADO);
            if (local.isPresent()) {
                return aprobado(local.get().getPlanCodigo(), local.get().getReferencia());
            }
            if (!pasarela.configurada()) {
                return new Resultado(SIN_ID, null, null, AVISO_SIN_CONFIGURAR);
            }
            // Cada consulta a la red cuenta; superado el tope se muestra pendiente sin consultar.
            if (!limite.reservar(LimiteIntentos.Ambito.RETORNO, String.valueOf(usuarioId), ip).permitida()) {
                return Resultado.de(PENDIENTE);
            }
            ResultadoConsulta consulta = pasarela.consultar(id);
            if (consulta instanceof ResultadoConsulta.NoEncontrada) {
                return Resultado.de(NO_ENCONTRADO);
            }
            if (!(consulta instanceof ResultadoConsulta.Encontrada encontrada)) {
                return Resultado.de(PENDIENTE);
            }
            ConfirmacionPagos.Resultado confirmado = confirmacion.confirmar(EventoPago.RETORNO,
                    encontrada.transaccion(), usuarioId, null, ip);
            return switch (confirmado.estado()) {
                case APROBADO -> aprobado(confirmado.planCodigo(), confirmado.referencia());
                case RECHAZADO -> Resultado.de(RECHAZADO);
                case PENDIENTE -> Resultado.de(PENDIENTE);
                case NO_ENCONTRADO, INCONSISTENTE, DUPLICADO -> Resultado.de(NO_ENCONTRADO);
            };
        } catch (RuntimeException e) {
            // Solo la clase: el mensaje podría traer datos. El webhook o la próxima recarga lo completan.
            log.error("Falló el retorno de un pago: {}", e.getClass().getName());
            return Resultado.de(PENDIENTE);
        }
    }

    private Resultado aprobado(String planCodigo, String referencia) {
        String nombre = planes.findById(planCodigo).map(Plan::getNombre).orElse("plan");
        return new Resultado(APROBADO, nombre, referencia, null);
    }
}
