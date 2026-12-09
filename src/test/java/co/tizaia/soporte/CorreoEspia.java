package co.tizaia.soporte;

import co.tizaia.correo.EnvioCorreo;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Guarda los correos "enviados" para que las pruebas extraigan el token del enlace. */
public class CorreoEspia implements EnvioCorreo {

    private static final Pattern TOKEN = Pattern.compile("#t=([A-Za-z0-9_-]{43})");

    /** Un correo capturado. */
    public record Mensaje(String para, String asunto, String texto) {
        /** Token del enlace (después de {@code #t=}), si el mensaje trae uno. */
        public Optional<String> token() {
            Matcher m = TOKEN.matcher(texto);
            return m.find() ? Optional.of(m.group(1)) : Optional.empty();
        }
    }

    private final List<Mensaje> enviados = new CopyOnWriteArrayList<>();
    private volatile boolean fallar;

    @Override
    public void enviar(String para, String asunto, String texto) {
        if (fallar) {
            throw new IllegalStateException("SMTP caido (prueba)");
        }
        enviados.add(new Mensaje(para, asunto, texto));
    }

    public List<Mensaje> enviados() {
        return List.copyOf(enviados);
    }

    /** Correos enviados a una direccion, del mas antiguo al mas nuevo. */
    public List<Mensaje> para(String email) {
        return enviados.stream().filter(m -> m.para().equals(email)).toList();
    }

    /** Ultimo correo a esa direccion con el asunto que contenga {@code asunto}. */
    public Optional<Mensaje> ultimo(String email, String asunto) {
        List<Mensaje> lista = para(email).stream().filter(m -> m.asunto().contains(asunto)).toList();
        return lista.isEmpty() ? Optional.empty() : Optional.of(lista.get(lista.size() - 1));
    }

    public Optional<String> ultimoToken(String email, String asunto) {
        return ultimo(email, asunto).flatMap(Mensaje::token);
    }

    public void simularFallo(boolean valor) {
        this.fallar = valor;
    }

    public void limpiar() {
        enviados.clear();
        fallar = false;
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuracion {

        @Bean
        @Primary
        public CorreoEspia correoEspia() {
            return new CorreoEspia();
        }
    }
}
