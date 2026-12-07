package br.com.auditpay.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Garante que a documentação (springdoc) sobe junto com a aplicação e não é capturada pelo
 * tratamento global de erros (RFC 7807).
 */
@SpringBootTest
@AutoConfigureMockMvc
class ApiDocsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("/v3/api-docs (sem token): especificação OpenAPI com as operações e a autenticação")
    void exposesOpenApiSpec() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.info.title").value("AuditPay AI"))
                .andExpect(jsonPath("$.paths['/api/v1/transactions'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transactions/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transactions'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transactions'].post.responses['422']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transactions'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transactions/{id}/audit'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/transactions/{id}/review'].post.responses['403']").exists())
                // Autenticação documentada: esquema bearer JWT aplicado a todas as operações
                .andExpect(jsonPath("$.components.securitySchemes['bearer-jwt'].scheme").value("bearer"))
                .andExpect(jsonPath("$.security[0]['bearer-jwt']").exists())
                // O analista vem do token: não aparece como parâmetro da revisão
                .andExpect(jsonPath("$.paths['/api/v1/transactions/{id}/review'].post.parameters[?(@.name == 'analyst')]")
                        .isEmpty())
                // Só a API de negócio é documentada; o Actuator fica de fora
                .andExpect(jsonPath("$.paths['/actuator/health']").doesNotExist())
                // A regra entre campos (isDistinctParties) não vaza como propriedade do schema
                .andExpect(jsonPath("$.components.schemas.TransactionRequestDTO.properties.distinctParties")
                        .doesNotExist());
    }

    @Test
    @DisplayName("/swagger-ui.html (sem token) redireciona para a interface, que é servida normalmente")
    void servesSwaggerUi() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/swagger-ui/index.html")));

        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("swagger-ui")));
    }

    @Test
    @DisplayName("Swagger UI com o tema do projeto: modo escuro ligado e paleta própria, sem perder a configuração do springdoc")
    void servesThemedSwaggerUi() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("class=\"dark-mode\"")))
                .andExpect(content().string(containsString("<title>AuditPay AI · API</title>")))
                .andExpect(content().string(containsString("swagger-initializer.js")));

        mockMvc.perform(get("/swagger-ui/index.css"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/css"))
                .andExpect(content().string(containsString("--ap-indigo")));

        // O inicializador continua o gerado pelo springdoc (aponta para a configuração da API, não para o exemplo)
        mockMvc.perform(get("/swagger-ui/swagger-initializer.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/v3/api-docs/swagger-config")));
    }
}
