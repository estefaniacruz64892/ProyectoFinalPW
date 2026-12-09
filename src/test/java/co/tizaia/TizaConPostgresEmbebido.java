package co.tizaia;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import org.springframework.boot.SpringApplication;

/**
 * Arranca la aplicacion con un PostgreSQL embebido en el puerto 8080, para demos
 * locales sin la base del equipo. Los datos viven en un directorio temporal y se
 * pierden al detener el proceso. Los secretos (.env) se leen igual que siempre.
 */
public final class TizaConPostgresEmbebido {

    private TizaConPostgresEmbebido() {
    }

    public static void main(String[] args) throws IOException {
        EmbeddedPostgres postgres = EmbeddedPostgres.builder().start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                postgres.close();
            } catch (IOException ignorada) {
                // Cierre al terminar la JVM.
            }
        }, "cierre-postgres-embebido"));

        // Las propiedades del sistema tienen prioridad sobre application.yml y .env.
        System.setProperty("spring.datasource.url", postgres.getJdbcUrl("postgres", "postgres"));
        System.setProperty("spring.datasource.username", "postgres");
        System.setProperty("spring.datasource.password", "");
        System.setProperty("server.port", "8080");

        SpringApplication.run(TizaApplication.class, args);
    }
}
