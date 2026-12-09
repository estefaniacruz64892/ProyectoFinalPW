package co.tizaia.vistas;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.tizaia.soporte.PruebaIntegracion;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Base de las pruebas de vistas: el usuario actual se simula con un mock. */
abstract class PruebaVistas extends PruebaIntegracion {

    @MockitoBean
    protected UsuarioActualVista usuarioActual;

    protected void iniciarSesionComo(String nombre, String rol) {
        when(usuarioActual.actual()).thenReturn(Optional.of(new UsuarioVista(
                nombre, "rectora@colegio.edu.co", "Colegio San José", "Rector(a)", rol,
                Instant.parse("2026-03-04T10:15:30Z"), permisosDe(rol))));
    }

    /** Permisos de cada rol segun la matriz del contrato (seccion 3). */
    protected static Set<String> permisosDe(String rol) {
        Set<String> permisos = new HashSet<>(Set.of("cuenta.ver", "pago.realizar", "historial.ver"));
        if (!rol.equals("pendiente")) {
            permisos.add("consulta.crear");
        }
        if (rol.equals("admin")) {
            permisos.addAll(Set.of("admin.resumen", "admin.usuarios", "admin.permisos", "admin.planes",
                    "admin.eventos"));
        }
        return permisos;
    }

    /** Pide la URL, exige 200 y devuelve el HTML. */
    protected String html(String url) throws Exception {
        return mvc.perform(get(URI.create(url))).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }
    protected void cerrarSesion() {
        when(usuarioActual.actual()).thenReturn(Optional.empty());
    }

    /** Renderiza la pagina en su contexto natural: login y registro anonimos; el resto, con un admin. */
    protected String paginaRenderizada(String url) throws Exception {
        if (url.equals("/login") || url.equals("/registro")) {
            cerrarSesion();
        } else {
            iniciarSesionComo("Ana Pérez", "admin");
        }
        return html(url);
    }
}
