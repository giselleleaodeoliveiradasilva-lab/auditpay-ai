package br.com.auditpay.infrastructure.config;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tema visual do Swagger UI (azul-marinho e índigo). Substitui só a {@code index.html} e a {@code index.css} do
 * Swagger UI; os scripts, o CSS base e a {@code swagger-initializer.js} gerada pelo springdoc continuam os
 * originais. Um controller tem prioridade sobre o mapeamento de recursos estáticos do springdoc, por isso as
 * duas rotas abaixo vencem as do webjar. Some junto com o Swagger UI quando ele está desligado (perfil prod).
 */
@Hidden
@RestController
@ConditionalOnProperty(name = "springdoc.swagger-ui.enabled", havingValue = "true", matchIfMissing = true)
public class SwaggerThemeController {

    private static final Resource INDEX_HTML = new ClassPathResource("swagger-theme/index.html");
    private static final Resource INDEX_CSS = new ClassPathResource("swagger-theme/index.css");
    private static final MediaType TEXT_CSS = MediaType.parseMediaType("text/css;charset=UTF-8");

    @GetMapping("/swagger-ui/index.html")
    public ResponseEntity<Resource> indexHtml() {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/html;charset=UTF-8")).body(INDEX_HTML);
    }

    @GetMapping("/swagger-ui/index.css")
    public ResponseEntity<Resource> indexCss() {
        return ResponseEntity.ok().contentType(TEXT_CSS).body(INDEX_CSS);
    }
}
