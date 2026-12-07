package br.com.auditpay.infrastructure.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Metadados da documentação OpenAPI exibida no Swagger UI ({@code /swagger-ui.html}). */
@Configuration
public class OpenApiConfig {

    private static final String BEARER_JWT = "bearer-jwt";

    @Bean
    public OpenAPI auditPayOpenApi(@Value("${auditpay.api.version:0.1.0}") String version) {
        return new OpenAPI().info(new Info()
                .title("AuditPay AI")
                .version(version)
                .description("""
                        Motor de análise de risco e antifraude de transações financeiras.

                        **Como a decisão é tomada**
                        1. **Regras duras:** valor acima do limite máximo por transação ou do limite acumulado \
                        de 24h do pagador → `REJECTED`; acima do limiar de análise → `UNDER_ANALYSIS`; \
                        caso contrário → `APPROVED`.
                        2. **IA (zona cinzenta):** só transações `UNDER_ANALYSIS` são pontuadas pela IA \
                        (nota de 0 a 100). Se a IA estiver desligada, falhar ou demorar, a transação permanece \
                        em análise humana: nunca é aprovada por falha.

                        A rejeição por regra é um resultado de negócio (**201 Created**), não um erro. \
                        Erros seguem a RFC 7807 (`application/problem+json`).""")
                .license(new License().name("Uso educacional / portfólio")))
                .components(new Components().addSecuritySchemes(BEARER_JWT, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("""
                                Token JWT no cabeçalho `Authorization: Bearer <token>`. Escopos (claim `scope`): \
                                `transactions:write` (submeter), `transactions:read` (consultar e listar), \
                                `transactions:review` (revisão manual), `transactions:audit` (trilha de auditoria). \
                                Localmente, gere um token com `scripts/dev-token.sh` ou `scripts/dev-token.ps1`.""")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_JWT));
    }

    /** Toda operação protegida pode responder 401 (sem token válido) e 403 (sem o escopo), em RFC 7807. */
    @Bean
    public OpenApiCustomizer securityResponses() {
        return openApi -> openApi.getPaths().values().forEach(path -> path.readOperations().forEach(operation -> {
            operation.getResponses().addApiResponse("401", problemResponse("Sem token ou token inválido/expirado"));
            operation.getResponses().addApiResponse("403", problemResponse("O token não tem o escopo exigido"));
        }));
    }

    private static ApiResponse problemResponse(String description) {
        return new ApiResponse().description(description).content(new Content().addMediaType(
                "application/problem+json",
                new MediaType().schema(new Schema<>().$ref("#/components/schemas/ProblemDetail"))));
    }
}
