package br.com.auditpay.integration;

import br.com.auditpay.domain.model.DecisionSource;
import br.com.auditpay.domain.model.RiskAssessmentAudit;
import br.com.auditpay.domain.model.RiskLevel;
import br.com.auditpay.domain.model.RiskReason;
import br.com.auditpay.domain.model.Transaction;
import br.com.auditpay.domain.model.TransactionStatus;
import br.com.auditpay.repository.IdempotencyRecordRepository;
import br.com.auditpay.repository.RiskAssessmentAuditRepository;
import br.com.auditpay.repository.TransactionRepository;
import br.com.auditpay.infrastructure.metrics.RiskMetrics;
import br.com.auditpay.support.FakeRiskScoringPort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import br.com.auditpay.support.TestJwts;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sobe a aplicação inteira (controller, service, domínio, JPA, Flyway e H2). A única peça trocada é a porta de
 * pontuação, por um fake determinístico. Também prova que as migrations e as entidades estão alinhadas
 * ({@code ddl-auto=validate}): se divergirem, o contexto nem sobe.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability // o Spring Boot desliga a exportação de métricas em testes; aqui ela é parte do contrato
class TransactionIntegrationTest {

    private static final String URL = "/api/v1/transactions";
    private static final String PAYER = "11111111-1111-1111-1111-111111111111";
    private static final String PAYEE = "22222222-2222-2222-2222-222222222222";

    @TestConfiguration
    static class FakeAiConfig {
        @Bean
        @Primary
        FakeRiskScoringPort fakeRiskScoringPort() {
            return new FakeRiskScoringPort();
        }
    }

    @Autowired
    private WebApplicationContext context;
    /** Toda requisição leva um token real com todos os escopos (ver {@link #authenticatedMockMvc()}). */
    private MockMvc mockMvc;
    @Autowired
    private TransactionRepository transactions;
    @Autowired
    private RiskAssessmentAuditRepository audits;
    @Autowired
    private IdempotencyRecordRepository idempotencyRecords;
    @Autowired
    private FakeRiskScoringPort ai;
    @Autowired
    private MeterRegistry meters;

    /**
     * MockMvc com a cadeia de segurança real e um token HS256 de verdade em toda requisição: os fluxos de ponta
     * a ponta passam pela validação do token, não por um usuário simulado.
     */
    @BeforeEach
    void authenticatedMockMvc() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + TestJwts.token(TestJwts.ANALYST, TestJwts.ALL_SCOPES)))
                .build();
    }

    @BeforeEach
    void cleanDatabase() {
        // Ordem respeita as chaves estrangeiras
        idempotencyRecords.deleteAll();
        audits.deleteAll();
        transactions.deleteAll();
        ai.reset();
    }

    private static String body(String amount, String type) {
        return """
                {"payerId":"%s","payeeId":"%s","amount":%s,"transactionType":"%s"}"""
                .formatted(PAYER, PAYEE, amount, type);
    }

    private MvcResult create(String amount) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body(amount, "PIX")))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private static UUID idOf(MvcResult result) throws Exception {
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    /** Contadores são acumulados entre testes (o contexto é compartilhado): compare sempre diferenças. */
    private double decisions(String source, String status) {
        Counter counter = meters.find(RiskMetrics.DECISIONS).tag("source", source).tag("status", status).counter();
        return counter == null ? 0 : counter.count();
    }

    private double replays() {
        return meters.get(RiskMetrics.IDEMPOTENT_REPLAYS).counter().count();
    }

    private List<DecisionSource> auditTrail(UUID id) {
        return audits.findByTransactionIdOrderByCreatedAtAsc(id).stream()
                .map(RiskAssessmentAudit::getDecisionSource)
                .toList();
    }

    @ParameterizedTest(name = "{0} ({1}) => {2}")
    @DisplayName("IA indisponível: classifica pelas regras, responde 201 e persiste com versão 0")
    @CsvSource({
            "100.00,   PIX,         APPROVED",
            "5000.00,  CREDIT_CARD, APPROVED",
            "5000.01,  PIX,         UNDER_ANALYSIS",
            "50000.00, CREDIT_CARD, UNDER_ANALYSIS",
            "50000.01, PIX,         REJECTED"
    })
    void classifiesAndPersists(String amount, String type, TransactionStatus expected) throws Exception {
        String json = mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body(amount, type)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value(expected.name()))
                .andReturn().getResponse().getContentAsString();

        Transaction saved = transactions.findById(UUID.fromString(JsonPath.read(json, "$.id"))).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(expected);
        assertThat(saved.getAmount()).isEqualByComparingTo(amount);
        assertThat(saved.getVersion()).isZero();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getRiskScore()).isNull();
    }

    @Test
    @DisplayName("zona cinzenta + IA com nota baixa: APPROVED, nota gravada, versão incrementada e trilha completa")
    void aiApprovesGreyZone() throws Exception {
        ai.willScore(12, RiskLevel.LOW, RiskReason.NO_RISK_SIGNALS);

        UUID id = idOf(create("6000.00"));

        Transaction saved = transactions.findById(id).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(TransactionStatus.APPROVED);
        assertThat(saved.getRiskScore()).isEqualTo(12.0);
        assertThat(saved.getVersion()).isEqualTo(1L);
        assertThat(auditTrail(id)).containsExactly(DecisionSource.HARD_RULES, DecisionSource.AI);
    }

    @Test
    @DisplayName("zona cinzenta + IA falhando: permanece UNDER_ANALYSIS com auditoria AI_FALLBACK")
    void aiFailureKeepsGreyZoneForHumans() throws Exception {
        UUID id = idOf(create("6000.00"));

        Transaction saved = transactions.findById(id).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(TransactionStatus.UNDER_ANALYSIS);
        assertThat(saved.getRiskScore()).isNull();
        assertThat(auditTrail(id)).containsExactly(DecisionSource.HARD_RULES, DecisionSource.AI_FALLBACK);
    }

    @Test
    @DisplayName("limite acumulado de 24h: a terceira transação que estoura o limite diário é REJECTED")
    void enforcesDailyLimit() throws Exception {
        create("50000.00");
        create("50000.00");

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body("0.01", "PIX")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    @DisplayName("transações rejeitadas não contam para o limite diário")
    void rejectedTransactionsDoNotCountTowardsDailyLimit() throws Exception {
        create("90000.00"); // REJECTED pelo limite por transação

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body("100.00", "PIX")))
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    @DisplayName("Idempotency-Key: a repetição devolve a mesma transação sem gravar outra")
    void idempotentReplay() throws Exception {
        String first = mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-1").content(body("100.00", "PIX")))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();

        String second = mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-1").content(body("100.0", "PIX")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(transactions.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Idempotency-Key reutilizada com outro payload: 422 e nada novo gravado")
    void idempotencyKeyReuseWithDifferentPayload() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-1").content(body("100.00", "PIX")))
                .andExpect(status().isCreated());

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-1").content(body("200.00", "PIX")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:idempotency-key-reuse"));

        assertThat(transactions.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("requisições simultâneas com a mesma Idempotency-Key geram uma única transação")
    void concurrentRequestsWithSameKey() throws Exception {
        double approvedBefore = decisions("hard_rules", "approved");
        double replaysBefore = replays();
        Callable<String> call = () -> mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-concorrente").content(body("100.00", "PIX")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        List<String> responses;
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Future<String>> futures = pool.invokeAll(List.of(call, call, call, call));
            responses = futures.stream().map(future -> {
                try {
                    return future.get();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            }).toList();
        }

        assertThat(responses).extracting(json -> (String) JsonPath.read(json, "$.id")).containsOnly(
                (String) JsonPath.read(responses.get(0), "$.id"));
        assertThat(transactions.count()).isEqualTo(1);
        // As requisições que perderam a corrida sofreram rollback: a métrica conta só a decisão que foi gravada
        assertThat(decisions("hard_rules", "approved") - approvedBefore).isEqualTo(1);
        assertThat(replays() - replaysBefore).isEqualTo(3);
    }

    @Test
    @DisplayName("/actuator/prometheus expõe as métricas de negócio, sem valores nem identificadores")
    void exposesBusinessMetrics() throws Exception {
        create("100.00");
        create("6000.00"); // IA indisponível: fallback

        String scrape = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(scrape)
                .contains("auditpay_decisions_total{application=\"auditpay-ai\",source=\"hard_rules\",status=\"approved\"}")
                .contains("auditpay_decisions_total{application=\"auditpay-ai\",source=\"ai_fallback\",status=\"under_analysis\"}")
                .contains("auditpay_ai_scoring_seconds_count{application=\"auditpay-ai\",outcome=\"unavailable\"}")
                .contains("auditpay_ai_scoring_seconds_bucket")
                .contains("auditpay_idempotency_replays_total")
                .doesNotContain(PAYER)
                .doesNotContain(PAYEE);
    }

    @Test
    @DisplayName("GET /{id}: devolve o estado atual; 404 para id inexistente")
    void findById() throws Exception {
        ai.willScore(55, RiskLevel.MEDIUM, RiskReason.HIGH_AMOUNT);
        UUID id = idOf(create("6000.00"));

        mockMvc.perform(get(URL + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_ANALYSIS"))
                .andExpect(jsonPath("$.riskScore").value(55.0));

        mockMvc.perform(get(URL + "/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:transaction-not-found"));
    }

    @Test
    @DisplayName("createdAt: UTC com Z e idêntico na criação, na consulta e na repetição idempotente")
    void createdAtIsStableUtcInstant() throws Exception {
        String created = mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-data").content(body("100.00", "PIX")))
                .andReturn().getResponse().getContentAsString();
        String createdAt = JsonPath.read(created, "$.createdAt");
        String id = JsonPath.read(created, "$.id");

        String fetched = mockMvc.perform(get(URL + "/" + id)).andReturn().getResponse().getContentAsString();
        String replayed = mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-data").content(body("100.00", "PIX")))
                .andReturn().getResponse().getContentAsString();

        assertThat(createdAt).endsWith("Z");
        assertThat((String) JsonPath.read(fetched, "$.createdAt")).isEqualTo(createdAt);
        assertThat((String) JsonPath.read(replayed, "$.createdAt")).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("revisão manual: analista aprova a zona cinzenta; trilha completa; segunda revisão é 409")
    void manualReviewFlow() throws Exception {
        UUID id = idOf(create("6000.00")); // IA indisponível: fica em análise

        mockMvc.perform(post(URL + "/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        mockMvc.perform(get(URL + "/" + id)).andExpect(jsonPath("$.status").value("APPROVED"));
        Transaction saved = transactions.findById(id).orElseThrow();
        assertThat(saved.getVersion()).isEqualTo(1L);
        assertThat(auditTrail(id)).containsExactly(
                DecisionSource.HARD_RULES, DecisionSource.AI_FALLBACK, DecisionSource.MANUAL_REVIEW);

        mockMvc.perform(post(URL + "/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECTED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:transaction-already-resolved"));
        assertThat(transactions.findById(id).orElseThrow().getStatus()).isEqualTo(TransactionStatus.APPROVED);
    }

    @Test
    @DisplayName("fila do analista: só UNDER_ANALYSIS, mais antigas primeiro, paginada; some depois da revisão")
    void analystQueue() throws Exception {
        create("100.00"); // aprovada pelas regras: fora da fila
        UUID first = idOf(create("6000.00"));
        UUID second = idOf(create("7000.00"));
        UUID third = idOf(create("8000.00"));

        mockMvc.perform(get(URL).param("status", "UNDER_ANALYSIS").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id", contains(first.toString(), second.toString())))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get(URL).param("status", "UNDER_ANALYSIS").param("size", "2").param("page", "1"))
                .andExpect(jsonPath("$.content[*].id", contains(third.toString())));

        mockMvc.perform(post(URL + "/" + first + "/review").contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"REJECTED\"}")).andExpect(status().isOk());

        mockMvc.perform(get(URL).param("status", "UNDER_ANALYSIS"))
                .andExpect(jsonPath("$.content[*].id", contains(second.toString(), third.toString())));
    }

    @Test
    @DisplayName("trilha de auditoria: regras, IA e analista (o sub do token), em ordem; 404 para id inexistente")
    void auditTrailEndToEnd() throws Exception {
        ai.willScore(55, RiskLevel.MEDIUM, RiskReason.HIGH_AMOUNT, RiskReason.UNUSUAL_HOUR);
        UUID id = idOf(create("6000.00")); // nota 55: continua em análise

        mockMvc.perform(post(URL + "/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"APPROVED\"}")).andExpect(status().isOk());

        mockMvc.perform(get(URL + "/" + id + "/audit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].source", contains("HARD_RULES", "AI", "MANUAL_REVIEW")))
                .andExpect(jsonPath("$[*].resultingStatus", contains("UNDER_ANALYSIS", "UNDER_ANALYSIS", "APPROVED")))
                .andExpect(jsonPath("$[1].riskScore").value(55.0))
                .andExpect(jsonPath("$[1].riskLevel").value("MEDIUM"))
                .andExpect(jsonPath("$[1].reasons", contains("HIGH_AMOUNT", "UNUSUAL_HOUR")))
                .andExpect(jsonPath("$[2].decidedBy").value(TestJwts.ANALYST))
                .andExpect(jsonPath("$[0].decidedBy").doesNotExist())
                .andExpect(jsonPath("$[2].createdAt", endsWith("Z")));

        mockMvc.perform(get(URL + "/" + UUID.randomUUID() + "/audit"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("revisão manual: transação decidida pelas regras não pode ser revista; id inexistente é 404")
    void manualReviewGuards() throws Exception {
        UUID approvedByRules = idOf(create("100.00"));

        mockMvc.perform(post(URL + "/" + approvedByRules + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECTED\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(post(URL + "/" + UUID.randomUUID() + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("400 não grava nada no banco")
    void invalidRequestIsNotPersisted() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body("-10", "PIX")))
                .andExpect(status().isBadRequest());

        assertThat(transactions.count()).isZero();
    }
}
