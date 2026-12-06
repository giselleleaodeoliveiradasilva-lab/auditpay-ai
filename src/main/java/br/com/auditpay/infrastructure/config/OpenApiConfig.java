package br.com.auditpay.infrastructure.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Metadados da documentação OpenAPI exibida no Swagger UI ({@code /swagger-ui.html}). */
@Configuration
public class OpenApiConfig {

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
                .license(new License().name("Uso educacional / portfólio")));
    }
}
