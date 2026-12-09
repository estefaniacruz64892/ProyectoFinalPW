package co.tizaia.config;

import co.tizaia.usuarios.InterceptorPermisos;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registra el interceptor de permisos ({@code @Permiso}) sobre toda la API. */
@Configuration
public class ConfiguracionMvc implements WebMvcConfigurer {

    private final InterceptorPermisos interceptorPermisos;

    public ConfiguracionMvc(InterceptorPermisos interceptorPermisos) {
        this.interceptorPermisos = interceptorPermisos;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registro) {
        registro.addInterceptor(interceptorPermisos).addPathPatterns("/api/**");
    }
}
