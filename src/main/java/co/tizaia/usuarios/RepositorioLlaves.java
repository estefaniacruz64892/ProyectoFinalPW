package co.tizaia.usuarios;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RepositorioLlaves extends JpaRepository<LlaveUsuario, Long> {
}
