package co.tizaia.soporte;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base de las pruebas de integracion: contexto completo, MockMvc y un unico
 * PostgreSQL embebido por JVM (se reutiliza entre clases de prueba).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({RelojPrueba.Configuracion.class, CorreoEspia.Configuracion.class})
public abstract class PruebaIntegracion {

    /** Llave de respaldo FIJA de pruebas (32 bytes en Base64); no es un secreto real. */
    public static final String LLAVE_RESPALDO_PRUEBA = "dGl6YS1wcnVlYmEtbGxhdmUtcmVzcGFsZG8tMDEyM3g=";

    private static final EmbeddedPostgres POSTGRES = iniciarPostgres();

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected RelojPrueba reloj;

    @DynamicPropertySource
    static void propiedadesBaseDeDatos(DynamicPropertyRegistry registro) {
        registro.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        registro.add("spring.datasource.username", () -> "postgres");
        registro.add("spring.datasource.password", () -> "");
        // Fijar lo que tambien puede venir de un .env del equipo, para que no afecte las pruebas.
        registro.add("tiza.admin.email", () -> "");
        registro.add("tiza.admin.password", () -> "");
        registro.add("tiza.wompi.public-key", () -> "pub_test_prueba");
        registro.add("tiza.wompi.private-key", () -> "prv_test_prueba");
        registro.add("tiza.wompi.integrity-secret", () -> "integridad_prueba");
        registro.add("tiza.wompi.events-secret", () -> "eventos_prueba");
        registro.add("tiza.base-url", () -> "http://localhost:8080");
        registro.add("tiza.contacto", () -> "");
        registro.add("tiza.respaldo.llave", () -> LLAVE_RESPALDO_PRUEBA);
        // Sin SMTP real; los envios se hacen en el hilo de la peticion y los captura CorreoEspia.
        registro.add("spring.mail.host", () -> "");
        registro.add("tiza.correo.remitente", () -> "");
        registro.add("tiza.correo.asincrono", () -> "false");
        // Nunca llamar a Gemini real desde las pruebas aunque el .env tenga llave: motor simulado.
        registro.add("tiza.gemini.api-key", () -> "");
        registro.add("tiza.correo.brevo-api-key", () -> "");
        // La tarea de vencimiento no corre sola en las pruebas: se invoca a mano.
        registro.add("tiza.vencimiento.activo", () -> "false");
    }

    @BeforeEach
    void restablecerReloj() {
        reloj.restablecer();
    }

    private static EmbeddedPostgres iniciarPostgres() {
        try {
            EmbeddedPostgres postgres = EmbeddedPostgres.builder().start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    postgres.close();
                } catch (IOException ignorada) {
                    // Cierre al terminar la JVM: nada que hacer si falla.
                }
            }, "cierre-postgres-embebido"));
            return postgres;
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo iniciar PostgreSQL embebido", e);
        }
    }
}
