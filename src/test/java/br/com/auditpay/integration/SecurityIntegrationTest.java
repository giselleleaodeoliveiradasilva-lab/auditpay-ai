package br.com.auditpay.integration;

import br.com.auditpay.support.TestJwts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Autenticação de ponta a ponta com tokens HS256 reais: assinatura, emissor, validade, {@code sub} obrigatório,
 * escopos por operação e respostas 401/403 em RFC 7807. Nenhum usuário simulado.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
class SecurityIntegrationTest {

    private static final String URL = "/api/v1/transactions";
    private static final String BODY = """
            {"payerId":"11111111-1111-1111-1111-111111111111","payeeId":"22222222-2222-2222-2222-222222222222",
             "amount":100.00,"transactionType":"PIX"}""";

    @Autowired
    private MockMvc mockMvc;

    private ResultActions createWith(String token) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private static void expectUnauthorized(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Bearer")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:unauthorized"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.instance").value(URL))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    @DisplayName("sem token: 401 em RFC 7807, com WWW-Authenticate: Bearer")
    void rejectsMissingToken() throws Exception {
        expectUnauthorized(mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY)));
    }

    static Stream<String> invalidTokens() {
        Instant past = Instant.now().minusSeconds(3600);
        return Stream.of(
                // assinado com outra chave
                TestJwts.sign(TestJwts.claims("sistema-pagamentos", "transactions:write").build(),
                        "another-secret-that-is-long-enough-0123456789"),
                // expirado
                TestJwts.sign(TestJwts.claims("sistema-pagamentos", "transactions:write")
                        .issueTime(Date.from(past.minusSeconds(60))).expirationTime(Date.from(past)).build(),
                        TestJwts.SECRET),
                // de outro emissor
                TestJwts.sign(TestJwts.claims("sistema-pagamentos", "transactions:write").issuer("https://evil.example")
                        .build(), TestJwts.SECRET),
                // sem sub: não dá para saber quem fez a operação
                TestJwts.sign(TestJwts.claims(null, "transactions:write").build(), TestJwts.SECRET),
                // nem é um JWT
                "nao-e-um-jwt");
    }

    @ParameterizedTest(name = "[{index}] token inválido → 401")
    @MethodSource("invalidTokens")
    @DisplayName("token com outra assinatura, expirado, de outro emissor, sem sub ou malformado: 401")
    void rejectsInvalidTokens(String token) throws Exception {
        expectUnauthorized(createWith(token));
    }

    @Test
    @DisplayName("token válido com o escopo certo: passa")
    void acceptsValidToken() throws Exception {
        createWith(TestJwts.token("sistema-pagamentos", "transactions:write")).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("token válido sem o escopo: 403 em RFC 7807, que não revela nada da transação")
    void rejectsMissingScope() throws Exception {
        String readOnly = TestJwts.token("consulta", "transactions:read");

        createWith(readOnly)
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("insufficient_scope")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:forbidden"));

        // Sem transactions:audit, o 403 vem antes de saber se a transação existe
        mockMvc.perform(get(URL + "/" + UUID.randomUUID() + "/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + readOnly))
                .andExpect(status().isForbidden());

        // O sistema que submete não lê a fila nem decide
        String writer = TestJwts.token("sistema-pagamentos", "transactions:write");
        mockMvc.perform(get(URL).param("status", "UNDER_ANALYSIS").header(HttpHeaders.AUTHORIZATION, "Bearer " + writer))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(URL + "/" + UUID.randomUUID() + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}").header(HttpHeaders.AUTHORIZATION, "Bearer " + writer))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("health e documentação ficam abertos; métricas exigem metrics:read")
    void actuatorAndDocs() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());

        mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwts.token("api", "transactions:read")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwts.token("prometheus", "metrics:read")))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(TestJwts.SECRET))));
    }

    @Test
    @DisplayName("rota inexistente: com token válido, 404 normal (a segurança não mascara o roteamento)")
    void unknownRouteWithToken() throws Exception {
        mockMvc.perform(get("/api/v1/nada").header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + TestJwts.token("api", TestJwts.ALL_SCOPES)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/nada")).andExpect(status().isUnauthorized());
    }
}
