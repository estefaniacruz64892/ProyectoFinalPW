package co.tizaia.consultas;

import static co.tizaia.usuarios.SesionPeticion.cuentaDe;
import static co.tizaia.usuarios.SesionPeticion.llaveDe;

import co.tizaia.usuarios.Permiso;
import co.tizaia.usuarios.Permisos;
import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints de consultas (contrato técnico, sección 6). Es fino: valida la entrada, toma la
 * cuenta y la llave de la sesión de la petición y delega en {@link ServicioConsultas}. Un id que
 * no sea un entero positivo se trata igual que uno ajeno o inexistente (404).
 */
@RestController
public class ConsultasControlador {

    private static final Pattern ID = Pattern.compile("[0-9]{1,18}");

    private final ServicioConsultas consultas;

    public ConsultasControlador(ServicioConsultas consultas) {
        this.consultas = consultas;
    }

    @GetMapping("/api/casos")
    @Permiso(Permisos.HISTORIAL_VER)
    public Salidas.ListaCasos listar(HttpServletRequest peticion) {
        return consultas.listar(cuentaDe(peticion).id(), llaveDe(peticion));
    }

    @PostMapping("/api/casos")
    @Permiso(Permisos.CONSULTA_CREAR)
    public ResponseEntity<Salidas.CasoCreado> crear(@RequestBody(required = false) Entradas.Texto cuerpo,
                                                    HttpServletRequest peticion) {
        String texto = Entradas.texto(cuerpo);
        Salidas.CasoCreado creado = consultas.crear(cuentaDe(peticion).id(), llaveDe(peticion), texto);
        return ResponseEntity.status(HttpStatus.CREATED).body(creado);
    }

    @GetMapping("/api/casos/{id}")
    @Permiso(Permisos.HISTORIAL_VER)
    public Salidas.CasoDetalle abrir(@PathVariable("id") String id, HttpServletRequest peticion) {
        return consultas.abrir(cuentaDe(peticion).id(), llaveDe(peticion), id(id));
    }

    @PatchMapping("/api/casos/{id}")
    @Permiso(Permisos.HISTORIAL_VER)
    public Salidas.ConTitulo renombrar(@PathVariable("id") String id,
                                       @RequestBody(required = false) Entradas.Titulo cuerpo,
                                       HttpServletRequest peticion) {
        long casoId = id(id);
        String titulo = Entradas.titulo(cuerpo);
        return consultas.renombrar(cuentaDe(peticion).id(), llaveDe(peticion), casoId, titulo);
    }

    @DeleteMapping("/api/casos/{id}")
    @Permiso(Permisos.HISTORIAL_VER)
    public Salidas.Ok eliminar(@PathVariable("id") String id, HttpServletRequest peticion) {
        return consultas.eliminar(cuentaDe(peticion).id(), id(id));
    }

    @PostMapping("/api/casos/{id}/mensajes")
    @Permiso(Permisos.CONSULTA_CREAR)
    public Salidas.ConRespuesta enviar(@PathVariable("id") String id,
                                       @RequestBody(required = false) Entradas.Texto cuerpo,
                                       HttpServletRequest peticion) {
        long casoId = id(id);
        String texto = Entradas.texto(cuerpo);
        return consultas.enviar(cuentaDe(peticion).id(), llaveDe(peticion), casoId, texto);
    }

    /** El cuerpo, si lo hay, se ignora (el front envía {@code usar_rag}). */
    @PostMapping("/api/casos/{id}/regenerar")
    @Permiso(Permisos.CONSULTA_CREAR)
    public Salidas.ConRespuesta regenerar(@PathVariable("id") String id, HttpServletRequest peticion) {
        return consultas.regenerar(cuentaDe(peticion).id(), llaveDe(peticion), id(id));
    }

    @PostMapping("/api/mensajes/{id}/valoracion")
    @Permiso(Permisos.HISTORIAL_VER)
    public Salidas.ConValoracion valorar(@PathVariable("id") String id,
                                         @RequestBody(required = false) Entradas.Valoracion cuerpo,
                                         HttpServletRequest peticion) {
        long mensajeId = id(id);
        int valor = Entradas.valor(cuerpo);
        return consultas.valorar(cuentaDe(peticion).id(), mensajeId, valor);
    }

    /** Entero positivo; cualquier otra cosa es "no existe". */
    private static long id(String texto) {
        if (!ID.matcher(texto).matches()) {
            throw ServicioConsultas.noExiste();
        }
        long id = Long.parseLong(texto);
        if (id <= 0) {
            throw ServicioConsultas.noExiste();
        }
        return id;
    }
}
