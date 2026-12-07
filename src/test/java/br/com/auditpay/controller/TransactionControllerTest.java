package br.com.auditpay.controller;

import br.com.auditpay.domain.model.Transaction;
import br.com.auditpay.domain.model.TransactionStatus;
import br.com.auditpay.domain.model.TransactionType;
import br.com.auditpay.domain.model.DecisionSource;
import br.com.auditpay.dto.AuditEntryDTO;
import br.com.auditpay.dto.PageResponseDTO;
import br.com.auditpay.dto.TransactionRequestDTO;
import br.com.auditpay.dto.TransactionResponseDTO;
import br.com.auditpay.exception.IdempotencyKeyConflictException;
import br.com.auditpay.exception.InvalidIdempotencyKeyException;
import br.com.auditpay.exception.TransactionAlreadyResolvedException;
import br.com.auditpay.exception.TransactionNotFoundException;
import br.com.auditpay.infrastructure.security.ProblemDetailsSecurityHandlers;
import br.com.auditpay.infrastructure.security.SecurityConfig;
import br.com.auditpay.service.ProcessingResult;
import br.com.auditpay.service.TransactionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP do controller. A autenticação é simulada com {@code @WithMockUser} (todos os escopos); a validação
 * real dos tokens é testada em {@code SecurityIntegrationTest}.
 */
@WebMvcTest(TransactionController.class)
@Import({SecurityConfig.class, ProblemDetailsSecurityHandlers.class})
@WithMockUser(username = TransactionControllerTest.ANALYST, authorities = {
        "SCOPE_transactions:write", "SCOPE_transactions:read", "SCOPE_transactions:review", "SCOPE_transactions:audit"})
class TransactionControllerTest {

    static final String ANALYST = "analista-maria";

    private static final String URL = "/api/v1/transactions";
    private static final String PAYER = "11111111-1111-1111-1111-111111111111";
    private static final String PAYEE = "22222222-2222-2222-2222-222222222222";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TransactionService service;

    private static String body(String amount, String type, String payer, String payee) {
        return """
                {"payerId":"%s","payeeId":"%s","amount":%s,"transactionType":"%s"}"""
                .formatted(payer, payee, amount, type);
    }

    private static TransactionResponseDTO response(TransactionStatus status) {
        return new TransactionResponseDTO(UUID.randomUUID(), UUID.fromString(PAYER), UUID.fromString(PAYEE),
                new BigDecimal("100.00"), TransactionType.PIX, status, null,
                Instant.parse("2026-10-20T12:00:00Z"));
    }

    @Test
    @DisplayName("201 Created com o resultado no corpo; riskScore nulo é omitido")
    void createsTransaction() throws Exception {
        when(service.processTransaction(any(TransactionRequestDTO.class), any()))
                .thenReturn(ProcessingResult.created(response(TransactionStatus.APPROVED)));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("100.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.transactionType").value("PIX"))
                .andExpect(jsonPath("$.riskScore").doesNotExist())
                // Instante em UTC, ISO-8601 com Z: o cliente não precisa adivinhar o fuso
                .andExpect(jsonPath("$.createdAt").value("2026-10-20T12:00:00Z"));
    }

    @Test
    @DisplayName("201 também quando a transação é rejeitada por regra: é resultado de negócio, não erro")
    void rejectedByRuleIsStillCreated() throws Exception {
        when(service.processTransaction(any(TransactionRequestDTO.class), any()))
                .thenReturn(ProcessingResult.created(response(TransactionStatus.REJECTED)));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("99999.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    @DisplayName("400 Problem Details: amount negativo")
    void rejectsNegativeAmount() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("-5", "PIX", PAYER, PAYEE)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:validation-error"))
                .andExpect(jsonPath("$.title").value("Dados inválidos"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.instance").value(URL))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.errors[0].field").value("amount"));

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("400: mais de 2 casas decimais")
    void rejectsTooManyDecimals() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("10.123", "PIX", PAYER, PAYEE)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("amount"));
    }

    @Test
    @DisplayName("400: campos obrigatórios ausentes")
    void rejectsMissingFields() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(4));
    }

    @Test
    @DisplayName("400: pagador e recebedor iguais")
    void rejectsSamePayerAndPayee() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("10.00", "PIX", PAYER, PAYER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message", containsString("devem ser diferentes")));
    }

    @Test
    @DisplayName("400: tipo de transação desconhecido lista os valores aceitos")
    void rejectsUnknownTransactionType() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("10.00", "BOLETO", PAYER, PAYEE)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:malformed-request"))
                .andExpect(jsonPath("$.detail", containsString("transactionType")))
                .andExpect(jsonPath("$.detail", containsString("CREDIT_CARD")));
    }

    @Test
    @DisplayName("400: JSON malformado e corpo ausente")
    void rejectsMalformedJsonAndMissingBody() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{payerId:"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:malformed-request"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("400: campo desconhecido (fail-on-unknown-properties)")
    void rejectsUnknownProperty() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"payerId":"%s","payeeId":"%s","amount":10.00,"transactionType":"PIX","riskScore":0.1}"""
                                .formatted(PAYER, PAYEE)))
                .andExpect(status().isBadRequest());
    }
    @Test
    @DisplayName("409: conflito de concorrência otimista")
    void optimisticLockConflict() throws Exception {
        when(service.processTransaction(any(TransactionRequestDTO.class), any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(Transaction.class, UUID.randomUUID()));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("10.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:concurrent-update"));
    }

    @Test
    @DisplayName("500: erro inesperado devolve mensagem genérica, sem vazar o detalhe interno")
    void unexpectedErrorDoesNotLeakDetails() throws Exception {
        when(service.processTransaction(any(TransactionRequestDTO.class), any()))
                .thenThrow(new IllegalStateException("segredo-interno-do-banco"));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("10.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:internal-error"))
                .andExpect(jsonPath("$.detail", not(containsString("segredo"))));
    }

    // ===== Etapa 2: Location, idempotência e consulta =====

    @Test
    @DisplayName("201 traz Location apontando para a consulta da transação")
    void createReturnsLocation() throws Exception {
        TransactionResponseDTO created = response(TransactionStatus.APPROVED);
        when(service.processTransaction(any(TransactionRequestDTO.class), any()))
                .thenReturn(ProcessingResult.created(created));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("100.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith(URL + "/" + created.id())))
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
    }

    @Test
    @DisplayName("repasse da Idempotency-Key ao serviço e Idempotent-Replayed na repetição")
    void replayedRequestIsFlagged() throws Exception {
        when(service.processTransaction(any(TransactionRequestDTO.class), eq("pedido-123")))
                .thenReturn(ProcessingResult.replayed(response(TransactionStatus.APPROVED)));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-123")
                        .content(body("100.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"));
    }

    @Test
    @DisplayName("422: Idempotency-Key reutilizada com outro payload")
    void idempotencyKeyReuseIs422() throws Exception {
        when(service.processTransaction(any(TransactionRequestDTO.class), any()))
                .thenThrow(new IdempotencyKeyConflictException());

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "pedido-123")
                        .content(body("100.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:idempotency-key-reuse"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    @DisplayName("400: Idempotency-Key fora do formato")
    void invalidIdempotencyKeyIs400() throws Exception {
        when(service.processTransaction(any(TransactionRequestDTO.class), any()))
                .thenThrow(new InvalidIdempotencyKeyException());

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "chave inválida")
                        .content(body("100.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:invalid-idempotency-key"));
    }

    @Test
    @DisplayName("GET /{id}: 200 com a transação, incluindo a nota de risco quando existe")
    void findsById() throws Exception {
        TransactionResponseDTO found = new TransactionResponseDTO(UUID.randomUUID(), UUID.fromString(PAYER),
                UUID.fromString(PAYEE), new BigDecimal("6000.00"), TransactionType.PIX,
                TransactionStatus.APPROVED, 12.5, Instant.parse("2026-10-20T12:00:00Z"));
        when(service.findById(found.id())).thenReturn(found);

        mockMvc.perform(get(URL + "/" + found.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(found.id().toString()))
                .andExpect(jsonPath("$.riskScore").value(12.5));
    }

    @Test
    @DisplayName("GET /{id}: 404 Problem Details quando não existe")
    void findByIdNotFound() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.findById(id)).thenThrow(new TransactionNotFoundException(id));

        mockMvc.perform(get(URL + "/" + id))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:transaction-not-found"))
                .andExpect(jsonPath("$.instance").value(URL + "/" + id));
    }

    @Test
    @DisplayName("GET /{id}: 400 quando o id não é UUID")
    void findByIdWithInvalidUuid() throws Exception {
        mockMvc.perform(get(URL + "/nao-e-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:malformed-request"));

        verifyNoInteractions(service);
    }

    // ===== Revisão manual =====

    @Test
    @DisplayName("POST /{id}/review: 200 com a transação decidida pelo analista")
    void reviewsTransaction() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.review(id, TransactionStatus.APPROVED, ANALYST)).thenReturn(response(TransactionStatus.APPROVED));

        mockMvc.perform(post(URL + "/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    @DisplayName("POST /{id}/review: 409 quando a transação já foi decidida")
    void reviewOfResolvedTransactionIs409() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.review(id, TransactionStatus.REJECTED, ANALYST))
                .thenThrow(new TransactionAlreadyResolvedException(id, TransactionStatus.APPROVED));

        mockMvc.perform(post(URL + "/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECTED\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:transaction-already-resolved"));
    }

    @Test
    @DisplayName("POST /{id}/review: 400 sem decisão ou com decisão que não seja final")
    void reviewRequiresFinalDecision() throws Exception {
        String url = URL + "/" + UUID.randomUUID() + "/review";

        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:validation-error"))
                .andExpect(jsonPath("$.errors[0].field").value("decision"));

        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"UNDER_ANALYSIS\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:malformed-request"))
                .andExpect(jsonPath("$.detail", containsString("APPROVED, REJECTED")));

        verifyNoInteractions(service);
    }

    // ===== Fila e trilha de auditoria =====

    @Test
    @DisplayName("GET ?status=UNDER_ANALYSIS: página no formato estável, com padrão page=0 e size=20")
    void listsQueue() throws Exception {
        when(service.findByStatus(TransactionStatus.UNDER_ANALYSIS, 0, 20)).thenReturn(
                new PageResponseDTO<>(List.of(response(TransactionStatus.UNDER_ANALYSIS)), 0, 20, 1, 1));

        mockMvc.perform(get(URL).param("status", "UNDER_ANALYSIS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].status").value("UNDER_ANALYSIS"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.pageable").doesNotExist());
    }

    @Test
    @DisplayName("GET listagem: status ausente, status inválido e paginação fora dos limites → 400")
    void rejectsInvalidListing() throws Exception {
        mockMvc.perform(get(URL))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:validation-error"))
                .andExpect(jsonPath("$.errors[0].field").value("status"));

        mockMvc.perform(get(URL).param("status", "PENDING"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:malformed-request"));

        mockMvc.perform(get(URL).param("status", "UNDER_ANALYSIS").param("size", "500").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:validation-error"))
                .andExpect(jsonPath("$.errors[*].field", containsInAnyOrder("size", "page")))
                .andExpect(jsonPath("$.errors[*].message", hasItem("size deve estar entre 1 e 100")));

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("GET /{id}/audit: lista as decisões; campos nulos omitidos; 404 se não existir")
    void returnsAuditTrail() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.auditTrail(id)).thenReturn(List.of(
                new AuditEntryDTO(DecisionSource.HARD_RULES, TransactionStatus.UNDER_ANALYSIS, null, null,
                        List.of("AMOUNT_ABOVE_ANALYSIS_THRESHOLD"), null, Instant.parse("2026-10-20T12:00:00Z")),
                new AuditEntryDTO(DecisionSource.MANUAL_REVIEW, TransactionStatus.APPROVED, null, null,
                        List.of("ANALYST_DECISION"), ANALYST, Instant.parse("2026-10-20T12:05:00Z"))));
        UUID unknown = UUID.randomUUID();
        when(service.auditTrail(unknown)).thenThrow(new TransactionNotFoundException(unknown));

        mockMvc.perform(get(URL + "/" + id + "/audit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].source").value("HARD_RULES"))
                .andExpect(jsonPath("$[0].reasons[0]").value("AMOUNT_ABOVE_ANALYSIS_THRESHOLD"))
                .andExpect(jsonPath("$[0].decidedBy").doesNotExist())
                .andExpect(jsonPath("$[0].riskScore").doesNotExist())
                .andExpect(jsonPath("$[1].decidedBy").value(ANALYST))
                .andExpect(jsonPath("$[1].createdAt").value("2026-10-20T12:05:00Z"));

        mockMvc.perform(get(URL + "/" + unknown + "/audit"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:transaction-not-found"));
    }

    @Test
    @WithMockUser(authorities = "SCOPE_transactions:read")
    @DisplayName("escopos: só leitura não submete, não revisa e não lê a auditoria (403)")
    void enforcesScopes() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body("100.00", "PIX", PAYER, PAYEE)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:auditpay:problem:forbidden"))
                .andExpect(jsonPath("$.instance").value(URL));
        mockMvc.perform(post(URL + "/" + id + "/review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(URL + "/" + id + "/audit")).andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("405: método não suportado também sai como Problem Details")
    void methodNotAllowedIsProblemDetails() throws Exception {
        mockMvc.perform(delete(URL))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.instance").value(URL))
                .andExpect(jsonPath("$.timestamp").exists());
    }
}