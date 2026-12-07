package br.com.auditpay.service;

import br.com.auditpay.domain.model.DecisionSource;
import br.com.auditpay.domain.model.IdempotencyRecord;
import br.com.auditpay.domain.model.PayerActivity;
import br.com.auditpay.domain.model.RiskAssessment;
import br.com.auditpay.domain.model.RiskAssessmentAudit;
import br.com.auditpay.domain.model.RiskLevel;
import br.com.auditpay.domain.model.RiskReason;
import br.com.auditpay.domain.model.Transaction;
import br.com.auditpay.domain.model.TransactionStatus;
import br.com.auditpay.domain.model.TransactionType;
import br.com.auditpay.domain.port.RiskAssessmentRequest;
import br.com.auditpay.domain.rules.AiDecisionPolicy;
import br.com.auditpay.domain.rules.HardRuleEngine;
import br.com.auditpay.dto.TransactionRequestDTO;
import br.com.auditpay.dto.TransactionResponseDTO;
import br.com.auditpay.exception.IdempotencyKeyConflictException;
import br.com.auditpay.exception.InvalidIdempotencyKeyException;
import br.com.auditpay.exception.TransactionAlreadyResolvedException;
import br.com.auditpay.exception.TransactionNotFoundException;
import br.com.auditpay.infrastructure.metrics.RiskMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import br.com.auditpay.repository.IdempotencyRecordRepository;
import br.com.auditpay.repository.RiskAssessmentAuditRepository;
import br.com.auditpay.repository.TransactionRepository;
import br.com.auditpay.support.FakeRiskScoringPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import br.com.auditpay.dto.AuditEntryDTO;
import br.com.auditpay.dto.PageResponseDTO;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes determinísticos do orquestrador: relógio fixo, fake da porta de IA e repositórios simulados em memória.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TransactionServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-10-20T03:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 20, 3, 0);
    private static final UUID PAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PAYEE = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String ANALYST = "analista-maria";

    @Mock
    private TransactionRepository transactions;
    @Mock
    private IdempotencyRecordRepository idempotencyRecords;
    @Mock
    private RiskAssessmentAuditRepository audits;
    @Mock
    private PlatformTransactionManager transactionManager;

    private final FakeRiskScoringPort ai = new FakeRiskScoringPort();
    private final Map<UUID, Transaction> store = new HashMap<>();
    private TransactionService service;
    private SimpleMeterRegistry meters;

    @BeforeEach
    void setUp() {
        HardRuleEngine rules = new HardRuleEngine(
                new BigDecimal("5000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00"));
        meters = new SimpleMeterRegistry();
        service = new TransactionService(transactions, idempotencyRecords, audits, rules,
                new AiDecisionPolicy(30, 80), ai, transactionManager, FIXED_CLOCK, new RiskMetrics(meters));

        // Simula o JPA: atribui o id ao persistir e devolve a mesma instância nas leituras
        when(transactions.saveAndFlush(any(Transaction.class))).thenAnswer(invocation -> {
            Transaction transaction = invocation.getArgument(0);
            if (transaction.getId() == null) {
                ReflectionTestUtils.setField(transaction, "id", UUID.randomUUID());
            }
            store.put(transaction.getId(), transaction);
            return transaction;
        });
        when(transactions.findById(any(UUID.class)))
                .thenAnswer(invocation -> Optional.ofNullable(store.get(invocation.<UUID>getArgument(0))));
        when(transactions.summarizeActivity(eq(PAYER), any())).thenReturn(PayerActivity.none());
    }

    private static TransactionRequestDTO request(String amount, TransactionType type) {
        return new TransactionRequestDTO(PAYER, PAYEE, new BigDecimal(amount), type);
    }

    private ProcessingResult process(String amount) {
        return service.processTransaction(request(amount, TransactionType.PIX), null);
    }

    private List<RiskAssessmentAudit> savedAudits() {
        ArgumentCaptor<RiskAssessmentAudit> captor = ArgumentCaptor.forClass(RiskAssessmentAudit.class);
        verify(audits, atLeastOnce()).save(captor.capture());
        return captor.getAllValues();
    }

    @Nested
    @DisplayName("Fase 1: regras duras")
    class HardRules {

        @Test
        @DisplayName("valor até o limiar: APPROVED, sem chamar a IA, com auditoria HARD_RULES")
        void approvesWithoutAi() {
            ProcessingResult result = process("150.50");

            assertThat(result.replayed()).isFalse();
            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.APPROVED);
            assertThat(result.transaction().riskScore()).isNull();
            assertThat(ai.requests()).isEmpty();
            assertThat(savedAudits()).singleElement().satisfies(audit -> {
                assertThat(audit.getDecisionSource()).isEqualTo(DecisionSource.HARD_RULES);
                assertThat(audit.getReasons()).isEqualTo(HardRuleEngine.REASON_WITHIN_LIMITS);
            });
        }

        @Test
        @DisplayName("acima do limite máximo: REJECTED, persistida para auditoria e sem IA")
        void rejectsAboveHardLimit() {
            ProcessingResult result = process("50000.01");

            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.REJECTED);
            verify(transactions).saveAndFlush(any(Transaction.class));
            assertThat(ai.requests()).isEmpty();
        }

        @Test
        @DisplayName("limite acumulado de 24h excedido: REJECTED, consultando a janela a partir do relógio")
        void rejectsWhenDailyLimitExceeded() {
            when(transactions.summarizeActivity(PAYER, NOW.minusHours(24)))
                    .thenReturn(new PayerActivity(4L, new BigDecimal("98000.00")));

            ProcessingResult result = process("3000.00");

            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.REJECTED);
            assertThat(savedAudits()).singleElement()
                    .extracting(RiskAssessmentAudit::getReasons)
                    .isEqualTo(HardRuleEngine.REASON_DAILY_LIMIT_EXCEEDED);
            assertThat(ai.requests()).isEmpty();
        }

        @Test
        @DisplayName("persiste os dados do pedido e a data do relógio injetado")
        void persistsRequestDataAndClockTime() {
            process("6000.00");
            Transaction saved = store.values().iterator().next();

            assertThat(saved.getPayerId()).isEqualTo(PAYER);
            assertThat(saved.getPayeeId()).isEqualTo(PAYEE);
            assertThat(saved.getAmount()).isEqualByComparingTo("6000.00");
            assertThat(saved.getCreatedAt()).isEqualTo(NOW);
        }
    }

    @Nested
    @DisplayName("Fases 2 e 3: IA na zona cinzenta")
    class AiScoring {

        @Test
        @DisplayName("envia à IA só atributos mínimos, sem identificadores das partes")
        void sendsMinimalAttributes() {
            when(transactions.summarizeActivity(eq(PAYER), any()))
                    .thenReturn(new PayerActivity(2L, new BigDecimal("1200.00")));
            ai.willScore(50, RiskLevel.MEDIUM, RiskReason.HIGH_AMOUNT);

            process("6000.00");

            assertThat(ai.requests()).singleElement().isEqualTo(new RiskAssessmentRequest(
                    TransactionType.PIX, new BigDecimal("6000.00"), 3, 2L, new BigDecimal("1200.00")));
            assertThat(RiskAssessmentRequest.class.getRecordComponents())
                    .extracting(component -> component.getName().toLowerCase())
                    .noneMatch(name -> name.contains("payerid") || name.contains("payeeid"));
        }

        @Test
        @DisplayName("nota baixa: APPROVED pela IA, com nota e auditoria AI")
        void lowScoreApproves() {
            ai.willScore(10, RiskLevel.LOW, RiskReason.NO_RISK_SIGNALS);

            ProcessingResult result = process("6000.00");

            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.APPROVED);
            assertThat(result.transaction().riskScore()).isEqualTo(10.0);
            assertThat(savedAudits()).extracting(RiskAssessmentAudit::getDecisionSource)
                    .containsExactly(DecisionSource.HARD_RULES, DecisionSource.AI);
            assertThat(savedAudits().get(1).getReasons()).isEqualTo("NO_RISK_SIGNALS");
        }

        @Test
        @DisplayName("nota alta: REJECTED pela IA")
        void highScoreRejects() {
            ai.willScore(92, RiskLevel.HIGH, RiskReason.UNUSUAL_HOUR, RiskReason.HIGH_AMOUNT);

            ProcessingResult result = process("6000.00");

            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.REJECTED);
            assertThat(result.transaction().riskScore()).isEqualTo(92.0);
            assertThat(savedAudits().get(1).getReasons()).isEqualTo("UNUSUAL_HOUR,HIGH_AMOUNT");
        }

        @Test
        @DisplayName("nota intermediária: continua UNDER_ANALYSIS, mas com a nota registrada")
        void mediumScoreKeepsUnderAnalysis() {
            ai.willScore(55, RiskLevel.MEDIUM, RiskReason.HIGH_VELOCITY);

            ProcessingResult result = process("6000.00");

            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.UNDER_ANALYSIS);
            assertThat(result.transaction().riskScore()).isEqualTo(55.0);
        }

        @ParameterizedTest(name = "{0}")
        @DisplayName("falha da IA (indisponível ou erro inesperado): permanece UNDER_ANALYSIS, nunca aprova")
        @ValueSource(strings = {"unavailable", "unexpected"})
        void aiFailureKeepsUnderAnalysis(String kind) {
            if (kind.equals("unexpected")) {
                ai.willFailWith(new IllegalStateException("boom"));
            }

            ProcessingResult result = process("6000.00");

            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.UNDER_ANALYSIS);
            assertThat(result.transaction().riskScore()).isNull();
            assertThat(savedAudits()).extracting(RiskAssessmentAudit::getDecisionSource)
                    .containsExactly(DecisionSource.HARD_RULES, DecisionSource.AI_FALLBACK);
            assertThat(savedAudits().get(1).getReasons()).isEqualTo(TransactionService.REASON_AI_UNAVAILABLE);
        }

        @Test
        @DisplayName("se outra decisão já resolveu a transação, a da IA é descartada")
        void discardsAiOutcomeWhenAlreadyResolved() {
            ai.willScore(5, RiskLevel.LOW, RiskReason.NO_RISK_SIGNALS);
            // Um analista resolve a transação (REJECTED) enquanto a IA pontua: a fase 3 relê o estado já resolvido
            when(transactions.findById(any(UUID.class))).thenAnswer(invocation -> {
                Transaction transaction = store.get(invocation.<UUID>getArgument(0));
                if (transaction != null && transaction.getStatus() == TransactionStatus.UNDER_ANALYSIS) {
                    ReflectionTestUtils.setField(transaction, "status", TransactionStatus.REJECTED);
                }
                return Optional.ofNullable(transaction);
            });

            ProcessingResult result = process("6000.00");

            assertThat(result.transaction().status()).isEqualTo(TransactionStatus.REJECTED);
            assertThat(result.transaction().riskScore()).isNull();
            assertThat(savedAudits()).extracting(RiskAssessmentAudit::getDecisionSource)
                    .containsExactly(DecisionSource.HARD_RULES);
        }

        @Test
        @DisplayName("conflito de @Version ao gravar a decisão da IA: prevalece o estado já gravado")
        void optimisticLockConflictKeepsStoredState() {
            ai.willScore(5, RiskLevel.LOW, RiskReason.NO_RISK_SIGNALS);
            // 1º commit: registro; 2º commit: resolução falha por versão; 3º: releitura
            doNothing()
                    .doThrow(new ObjectOptimisticLockingFailureException(Transaction.class, UUID.randomUUID()))
                    .doNothing()
                    .when(transactionManager).commit(any());

            ProcessingResult result = process("6000.00");

            // O erro não é propagado: a transação é relida (resolução + releitura = 2 leituras)
            UUID id = result.transaction().id();
            assertThat(id).isNotNull();
            verify(transactions, times(2)).findById(id);
        }
    }

    @Nested
    @DisplayName("Idempotência")
    class Idempotency {

        @Test
        @DisplayName("mesma chave e mesmo payload: devolve o resultado original sem processar de novo")
        void replaysSameRequest() {
            TransactionRequestDTO request = request("100.00", TransactionType.PIX);
            Transaction original = Transaction.create(PAYER, PAYEE, new BigDecimal("100.00"),
                    TransactionType.PIX, TransactionStatus.APPROVED, NOW);
            UUID id = UUID.randomUUID();
            ReflectionTestUtils.setField(original, "id", id);
            store.put(id, original);
            when(idempotencyRecords.findById("key-1")).thenReturn(Optional.of(
                    IdempotencyRecord.create("key-1", TransactionService.fingerprint(request), id, NOW)));

            ProcessingResult result = service.processTransaction(request, "key-1");

            assertThat(result.replayed()).isTrue();
            assertThat(result.transaction().id()).isEqualTo(id);
            verify(transactions, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("100.0 e 100.00 têm a mesma impressão digital")
        void fingerprintIgnoresScale() {
            assertThat(TransactionService.fingerprint(request("100.0", TransactionType.PIX)))
                    .isEqualTo(TransactionService.fingerprint(request("100.00", TransactionType.PIX)))
                    .isNotEqualTo(TransactionService.fingerprint(request("100.00", TransactionType.CREDIT_CARD)));
        }

        @Test
        @DisplayName("mesma chave com payload diferente: 422 (IdempotencyKeyConflictException)")
        void rejectsKeyReuseWithDifferentPayload() {
            when(idempotencyRecords.findById("key-1")).thenReturn(Optional.of(IdempotencyRecord.create(
                    "key-1", TransactionService.fingerprint(request("999.00", TransactionType.PIX)),
                    UUID.randomUUID(), NOW)));

            assertThatThrownBy(() -> service.processTransaction(request("100.00", TransactionType.PIX), "key-1"))
                    .isInstanceOf(IdempotencyKeyConflictException.class);
            verify(transactions, never()).saveAndFlush(any());
        }

        @ParameterizedTest
        @DisplayName("chave fora do formato: 400 (InvalidIdempotencyKeyException)")
        @ValueSource(strings = {"", "com espaço", "<script>", "a/b"})
        void rejectsMalformedKey(String key) {
            assertThatThrownBy(() -> service.processTransaction(request("100.00", TransactionType.PIX), key))
                    .isInstanceOf(InvalidIdempotencyKeyException.class);
        }

        @Test
        @DisplayName("corrida entre duas requisições com a mesma chave: a perdedora devolve o resultado da vencedora")
        void concurrentDuplicateReplaysWinner() {
            TransactionRequestDTO request = request("100.00", TransactionType.PIX);
            Transaction winner = Transaction.create(PAYER, PAYEE, new BigDecimal("100.00"),
                    TransactionType.PIX, TransactionStatus.APPROVED, NOW);
            UUID winnerId = UUID.randomUUID();
            ReflectionTestUtils.setField(winner, "id", winnerId);
            store.put(winnerId, winner);
            IdempotencyRecord record = IdempotencyRecord.create(
                    "key-1", TransactionService.fingerprint(request), winnerId, NOW);
            // Na primeira consulta a chave ainda não existe; depois da violação de PK, já existe
            when(idempotencyRecords.findById("key-1")).thenReturn(Optional.empty(), Optional.of(record));
            doThrow(new DataIntegrityViolationException("duplicate key"))
                    .when(idempotencyRecords).saveAndFlush(any(IdempotencyRecord.class));

            ProcessingResult result = service.processTransaction(request, "key-1");

            assertThat(result.replayed()).isTrue();
            assertThat(result.transaction().id()).isEqualTo(winnerId);
        }
    }

    @Nested
    @DisplayName("Revisão manual")
    class ManualReview {

        private UUID underAnalysis() {
            return process("6000.00").transaction().id(); // IA indisponível: fica em análise
        }

        @Test
        @DisplayName("analista aprova uma transação em análise: status final e auditoria MANUAL_REVIEW")
        void approvesTransactionUnderAnalysis() {
            UUID id = underAnalysis();

            TransactionResponseDTO result = service.review(id, TransactionStatus.APPROVED, ANALYST);

            assertThat(result.status()).isEqualTo(TransactionStatus.APPROVED);
            assertThat(store.get(id).getStatus()).isEqualTo(TransactionStatus.APPROVED);
            assertThat(savedAudits()).last().satisfies(audit -> {
                assertThat(audit.getDecisionSource()).isEqualTo(DecisionSource.MANUAL_REVIEW);
                assertThat(audit.getResultingStatus()).isEqualTo(TransactionStatus.APPROVED);
                assertThat(audit.getReasons()).isEqualTo(RiskAssessmentAudit.REASON_ANALYST_DECISION);
                assertThat(audit.getDecidedBy()).isEqualTo(ANALYST);
            });
        }

        @Test
        @DisplayName("preserva a nota da IA como histórico")
        void keepsAiScore() {
            ai.willScore(55, RiskLevel.MEDIUM, RiskReason.HIGH_VELOCITY);
            UUID id = underAnalysis();

            TransactionResponseDTO result = service.review(id, TransactionStatus.REJECTED, ANALYST);

            assertThat(result.status()).isEqualTo(TransactionStatus.REJECTED);
            assertThat(result.riskScore()).isEqualTo(55.0);
        }

        @Test
        @DisplayName("transação já decidida: 409 (TransactionAlreadyResolvedException), sem nova auditoria")
        void rejectsAlreadyResolved() {
            UUID id = process("100.00").transaction().id(); // APPROVED pelas regras

            assertThatThrownBy(() -> service.review(id, TransactionStatus.REJECTED, ANALYST))
                    .isInstanceOf(TransactionAlreadyResolvedException.class)
                    .hasMessageContaining("APPROVED");
            assertThat(store.get(id).getStatus()).isEqualTo(TransactionStatus.APPROVED);
            assertThat(savedAudits()).extracting(RiskAssessmentAudit::getDecisionSource)
                    .containsExactly(DecisionSource.HARD_RULES);
        }

        @Test
        @DisplayName("transação inexistente: 404")
        void rejectsUnknownTransaction() {
            assertThatThrownBy(() -> service.review(UUID.randomUUID(), TransactionStatus.APPROVED, ANALYST))
                    .isInstanceOf(TransactionNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("Métricas")
    class Metrics {

        private double decisions(String source, String status) {
            Counter counter = meters.find(RiskMetrics.DECISIONS).tag("source", source).tag("status", status).counter();
            return counter == null ? 0 : counter.count();
        }

        private long aiCalls(String outcome) {
            Timer timer = meters.find(RiskMetrics.AI_SCORING).tag("outcome", outcome).timer();
            return timer == null ? 0 : timer.count();
        }

        @Test
        @DisplayName("regras duras: conta a decisão por fonte e status; sem chamada à IA")
        void countsHardRuleDecisions() {
            process("100.00");
            process("60000.00");

            assertThat(decisions("hard_rules", "approved")).isEqualTo(1);
            assertThat(decisions("hard_rules", "rejected")).isEqualTo(1);
            assertThat(meters.find(RiskMetrics.AI_SCORING).timers()).isEmpty();
        }

        @Test
        @DisplayName("IA respondendo: mede a chamada como success e conta a decisão da IA")
        void countsAiDecisions() {
            ai.willScore(90, RiskLevel.HIGH, RiskReason.HIGH_AMOUNT);

            process("6000.00");

            assertThat(aiCalls("success")).isEqualTo(1);
            assertThat(decisions("hard_rules", "under_analysis")).isEqualTo(1);
            assertThat(decisions("ai", "rejected")).isEqualTo(1);
        }

        @Test
        @DisplayName("IA indisponível ou com erro inesperado: mede como unavailable/error e conta o fallback")
        void countsAiFailures() {
            process("6000.00"); // o fake começa indisponível
            ai.willFailWith(new IllegalStateException("bug"));
            process("7000.00");

            assertThat(aiCalls("unavailable")).isEqualTo(1);
            assertThat(aiCalls("error")).isEqualTo(1);
            assertThat(decisions("ai_fallback", "under_analysis")).isEqualTo(2);
        }

        @Test
        @DisplayName("revisão manual é contada como MANUAL_REVIEW")
        void countsManualReview() {
            UUID id = process("6000.00").transaction().id();
            service.review(id, TransactionStatus.APPROVED, ANALYST);

            assertThat(decisions("manual_review", "approved")).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("Fila e trilha de auditoria")
    class QueueAndAudit {

        @Test
        @DisplayName("fila: pede ao banco o status, a página e a ordem mais antigas primeiro (id desempata)")
        void listsByStatusOldestFirst() {
            Transaction waiting = Transaction.create(PAYER, PAYEE, new BigDecimal("6000.00"), TransactionType.PIX,
                    TransactionStatus.UNDER_ANALYSIS, NOW);
            ReflectionTestUtils.setField(waiting, "id", UUID.randomUUID());
            when(transactions.findByStatus(eq(TransactionStatus.UNDER_ANALYSIS), any(Pageable.class)))
                    .thenAnswer(invocation -> new PageImpl<>(List.of(waiting), invocation.getArgument(1), 41));

            PageResponseDTO<TransactionResponseDTO> page = service.findByStatus(TransactionStatus.UNDER_ANALYSIS, 2, 20);

            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            verify(transactions).findByStatus(eq(TransactionStatus.UNDER_ANALYSIS), pageable.capture());
            assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
            assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
            assertThat(pageable.getValue().getSort()).isEqualTo(Sort.by("createdAt", "id").ascending());
            assertThat(page.content()).extracting(TransactionResponseDTO::id).containsExactly(waiting.getId());
            assertThat(page.totalElements()).isEqualTo(41);
            assertThat(page.totalPages()).isEqualTo(3);
        }

        @Test
        @DisplayName("trilha: converte cada registro em códigos, com o analista só na revisão manual")
        void mapsAuditTrail() {
            UUID id = UUID.randomUUID();
            when(transactions.existsById(id)).thenReturn(true);
            when(audits.findByTransactionIdOrderByCreatedAtAsc(id)).thenReturn(List.of(
                    RiskAssessmentAudit.hardRules(id, TransactionStatus.UNDER_ANALYSIS, "AMOUNT_ABOVE_ANALYSIS_THRESHOLD", NOW),
                    RiskAssessmentAudit.ai(id, TransactionStatus.UNDER_ANALYSIS, new RiskAssessment(55, RiskLevel.MEDIUM,
                            List.of(RiskReason.HIGH_AMOUNT, RiskReason.UNUSUAL_HOUR)), NOW.plusSeconds(1)),
                    RiskAssessmentAudit.manualReview(id, TransactionStatus.REJECTED, ANALYST, NOW.plusSeconds(2))));

            List<AuditEntryDTO> trail = service.auditTrail(id);

            assertThat(trail).extracting(AuditEntryDTO::source).containsExactly(
                    DecisionSource.HARD_RULES, DecisionSource.AI, DecisionSource.MANUAL_REVIEW);
            assertThat(trail.get(1).reasons()).containsExactly("HIGH_AMOUNT", "UNUSUAL_HOUR");
            assertThat(trail.get(1).riskScore()).isEqualTo(55.0);
            assertThat(trail.get(0).decidedBy()).isNull();
            assertThat(trail.get(2).decidedBy()).isEqualTo(ANALYST);
            assertThat(trail.get(2).createdAt()).isEqualTo(Instant.parse("2026-10-20T03:00:02Z"));
        }

        @Test
        @DisplayName("trilha de transação inexistente: 404")
        void auditTrailOfUnknownTransaction() {
            assertThatThrownBy(() -> service.auditTrail(UUID.randomUUID()))
                    .isInstanceOf(TransactionNotFoundException.class);
        }
    }

    @Test
    @DisplayName("findById: 404 quando não existe")
    void findByIdNotFound() {
        assertThatThrownBy(() -> service.findById(UUID.randomUUID()))
                .isInstanceOf(TransactionNotFoundException.class);
    }
}
