package br.com.auditpay.service;

import br.com.auditpay.domain.model.DecisionSource;
import br.com.auditpay.domain.model.IdempotencyRecord;
import br.com.auditpay.domain.model.PayerActivity;
import br.com.auditpay.domain.model.RiskAssessment;
import br.com.auditpay.domain.model.RiskAssessmentAudit;
import br.com.auditpay.domain.model.Transaction;
import br.com.auditpay.domain.model.TransactionStatus;
import br.com.auditpay.domain.port.RiskAssessmentRequest;
import br.com.auditpay.domain.port.RiskScoringPort;
import br.com.auditpay.domain.port.RiskScoringUnavailableException;
import br.com.auditpay.domain.rules.AiDecisionPolicy;
import br.com.auditpay.domain.rules.HardRuleEngine;
import br.com.auditpay.domain.rules.RiskDecision;
import br.com.auditpay.dto.AuditEntryDTO;
import br.com.auditpay.dto.PageResponseDTO;
import br.com.auditpay.dto.TransactionRequestDTO;
import br.com.auditpay.dto.TransactionResponseDTO;
import br.com.auditpay.exception.IdempotencyKeyConflictException;
import br.com.auditpay.exception.InvalidIdempotencyKeyException;
import br.com.auditpay.exception.TransactionAlreadyResolvedException;
import br.com.auditpay.exception.TransactionNotFoundException;
import br.com.auditpay.infrastructure.metrics.RiskMetrics;
import br.com.auditpay.infrastructure.metrics.RiskMetrics.AiOutcome;
import io.micrometer.core.instrument.Timer;
import br.com.auditpay.repository.IdempotencyRecordRepository;
import br.com.auditpay.repository.RiskAssessmentAuditRepository;
import br.com.auditpay.repository.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Orquestra o processamento em três fases, de modo que <b>nenhuma chamada à IA aconteça dentro de uma
 * transação de banco</b> (uma IA lenta não pode segurar conexões nem bloqueios):
 * <ol>
 *   <li><b>Registro (transação curta):</b> regras duras (incluindo o limite acumulado de 24h), gravação da
 *       transação, da trilha de auditoria e da Idempotency-Key.</li>
 *   <li><b>Pontuação (sem transação):</b> só se o status for {@code UNDER_ANALYSIS}; qualquer falha, timeout ou
 *       resposta inválida mantém a transação em análise humana.</li>
 *   <li><b>Resolução (transação curta):</b> recarrega a transação e aplica a nota e o status final. O
 *       {@code @Version} da entidade protege contra decisões concorrentes; se alguém já resolveu, a decisão
 *       da IA é descartada.</li>
 * </ol>
 */
@Service
public class TransactionService {

    private static final Logger log = LoggerFactory.getLogger(TransactionService.class);
    static final String REASON_AI_UNAVAILABLE = "AI_UNAVAILABLE";
    private static final Duration ACTIVITY_WINDOW = Duration.ofHours(24);
    private static final Pattern IDEMPOTENCY_KEY_FORMAT = Pattern.compile("^[A-Za-z0-9._:-]{1,100}$");

    private final TransactionRepository transactions;
    private final IdempotencyRecordRepository idempotencyRecords;
    private final RiskAssessmentAuditRepository audits;
    private final HardRuleEngine hardRules;
    private final AiDecisionPolicy aiPolicy;
    private final RiskScoringPort riskScoring;
    private final Clock clock;
    private final RiskMetrics metrics;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    public TransactionService(TransactionRepository transactions,
                              IdempotencyRecordRepository idempotencyRecords,
                              RiskAssessmentAuditRepository audits,
                              HardRuleEngine hardRules,
                              AiDecisionPolicy aiPolicy,
                              RiskScoringPort riskScoring,
                              PlatformTransactionManager transactionManager,
                              Clock clock,
                              RiskMetrics metrics) {
        this.transactions = transactions;
        this.idempotencyRecords = idempotencyRecords;
        this.audits = audits;
        this.hardRules = hardRules;
        this.aiPolicy = aiPolicy;
        this.riskScoring = riskScoring;
        this.clock = clock;
        this.metrics = metrics;
        this.writeTx = new TransactionTemplate(transactionManager);
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
    }

    /**
     * Processa uma transação.
     *
     * @param idempotencyKey cabeçalho opcional; com a mesma chave e o mesmo payload, devolve o resultado
     *                       original sem processar de novo
     */
    public ProcessingResult processTransaction(TransactionRequestDTO request, @Nullable String idempotencyKey) {
        String key = validateKey(idempotencyKey);
        String fingerprint = fingerprint(request);

        if (key != null) {
            Optional<ProcessingResult> replay = findReplay(key, fingerprint);
            if (replay.isPresent()) {
                metrics.idempotentReplay();
                return replay.get();
            }
        }

        // Fase 1: registro
        Registration registration;
        try {
            registration = Objects.requireNonNull(writeTx.execute(status -> register(request, key, fingerprint)));
        } catch (DataIntegrityViolationException ex) {
            // Duas requisições simultâneas com a mesma chave: a que perdeu a corrida cai aqui e repete o resultado
            if (key != null) {
                ProcessingResult replayed = findReplay(key, fingerprint).orElseThrow(() -> ex);
                metrics.idempotentReplay();
                return replayed;
            }
            throw ex;
        }

        // Fases 2 e 3: pontuação e resolução, só para a zona cinzenta
        Transaction current = registration.transaction();
        if (registration.assessmentRequest() != null) {
            current = scoreAndResolve(current.getId(), registration.assessmentRequest());
        }

        return ProcessingResult.created(TransactionResponseDTO.from(current));
    }

    /** @throws TransactionNotFoundException se o id não existir */
    public TransactionResponseDTO findById(UUID id) {
        return Objects.requireNonNull(readTx.execute(status ->
                transactions.findById(id)
                        .map(TransactionResponseDTO::from)
                        .orElseThrow(() -> new TransactionNotFoundException(id))));
    }

    /**
     * Transações em um status, das mais antigas para as mais novas: com {@code UNDER_ANALYSIS}, é a fila do
     * analista (quem espera há mais tempo vem primeiro). O id desempata, para a paginação ser estável.
     */
    public PageResponseDTO<TransactionResponseDTO> findByStatus(TransactionStatus status, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("createdAt", "id").ascending());
        return Objects.requireNonNull(readTx.execute(tx ->
                PageResponseDTO.from(transactions.findByStatus(status, pageRequest), TransactionResponseDTO::from)));
    }

    /**
     * Trilha de auditoria de uma transação, em ordem cronológica.
     *
     * @throws TransactionNotFoundException se o id não existir
     */
    public List<AuditEntryDTO> auditTrail(UUID id) {
        return Objects.requireNonNull(readTx.execute(tx -> {
            if (!transactions.existsById(id)) {
                throw new TransactionNotFoundException(id);
            }
            return audits.findByTransactionIdOrderByCreatedAtAsc(id).stream().map(AuditEntryDTO::from).toList();
        }));
    }

    /**
     * Decisão de um analista humano sobre uma transação em análise.
     * <p>
     * O {@code saveAndFlush} força a checagem do {@code @Version} aqui dentro: se a IA (ou outro analista)
     * gravou uma decisão no meio do caminho, sobe {@code OptimisticLockingFailureException} (HTTP 409).
     *
     * @param analystId quem decidiu (o {@code sub} do token), gravado na trilha de auditoria
     * @throws TransactionNotFoundException        se o id não existir
     * @throws TransactionAlreadyResolvedException se a transação não estiver mais em análise
     */
    public TransactionResponseDTO review(UUID id, TransactionStatus decision, String analystId) {
        return Objects.requireNonNull(writeTx.execute(status -> {
            Transaction transaction = transactions.findById(id)
                    .orElseThrow(() -> new TransactionNotFoundException(id));
            if (transaction.getStatus() != TransactionStatus.UNDER_ANALYSIS) {
                throw new TransactionAlreadyResolvedException(id, transaction.getStatus());
            }
            transaction.resolveManually(decision);
            Transaction saved = transactions.saveAndFlush(transaction);
            audits.save(RiskAssessmentAudit.manualReview(id, decision, analystId, now()));
            metrics.decisionRecorded(DecisionSource.MANUAL_REVIEW, decision);

            log.info("Transaction resolved by manual review: id={}, status={}", id, decision);
            return TransactionResponseDTO.from(saved);
        }));
    }

    // ===== Fase 1 =====

    private Registration register(TransactionRequestDTO request, @Nullable String key, String fingerprint) {
        LocalDateTime now = now();
        PayerActivity activity = transactions.summarizeActivity(request.payerId(), now.minus(ACTIVITY_WINDOW));
        RiskDecision decision = hardRules.evaluate(request.amount(), activity);

        Transaction saved = transactions.saveAndFlush(Transaction.create(
                request.payerId(), request.payeeId(), request.amount(),
                request.transactionType(), decision.status(), now));

        audits.save(RiskAssessmentAudit.hardRules(saved.getId(), decision.status(), decision.reasonCode(), now));
        metrics.decisionRecorded(DecisionSource.HARD_RULES, decision.status());

        if (key != null) {
            // saveAndFlush: a violação da chave primária estoura aqui, não no commit
            idempotencyRecords.saveAndFlush(IdempotencyRecord.create(key, fingerprint, saved.getId(), now));
        }

        // Só atributos mínimos, sem identificadores de pagador/recebedor, seguem para a IA
        RiskAssessmentRequest assessmentRequest = decision.status() == TransactionStatus.UNDER_ANALYSIS
                ? new RiskAssessmentRequest(request.transactionType(), saved.getAmount(), now.getHour(),
                activity.transactionCount(), activity.totalAmount())
                : null;

        log.info("Transaction registered: id={}, type={}, status={}, reason={}",
                saved.getId(), saved.getTransactionType(), saved.getStatus(), decision.reasonCode());

        return new Registration(saved, assessmentRequest);
    }

    private record Registration(Transaction transaction, @Nullable RiskAssessmentRequest assessmentRequest) {
    }

    // ===== Fases 2 e 3 =====

    private Transaction scoreAndResolve(UUID transactionId, RiskAssessmentRequest assessmentRequest) {
        Optional<RiskAssessment> assessment = requestAssessment(assessmentRequest);
        try {
            return Objects.requireNonNull(writeTx.execute(status -> resolve(transactionId, assessment)));
        } catch (OptimisticLockingFailureException ex) {
            // Outra decisão (ex.: um analista) venceu a corrida: a dela prevalece e a da IA é descartada
            log.warn("Concurrent update while resolving transaction {}; discarding AI outcome", transactionId);
            metrics.aiOutcomeDiscarded();
            return Objects.requireNonNull(readTx.execute(status -> transactions.findById(transactionId).orElseThrow()));
        }
    }

    /** Qualquer falha vira {@code Optional.empty()}: nunca se aprova nada por causa de um erro. */
    private Optional<RiskAssessment> requestAssessment(RiskAssessmentRequest assessmentRequest) {
        Timer.Sample sample = metrics.startAiCall();
        try {
            RiskAssessment assessment = riskScoring.assess(assessmentRequest);
            metrics.stopAiCall(sample, AiOutcome.SUCCESS);
            return Optional.of(assessment);
        } catch (RiskScoringUnavailableException ex) {
            metrics.stopAiCall(sample, AiOutcome.UNAVAILABLE);
            log.warn("AI scoring unavailable ({}); keeping transaction UNDER_ANALYSIS", ex.getMessage());
        } catch (RuntimeException ex) {
            metrics.stopAiCall(sample, AiOutcome.ERROR);
            log.error("Unexpected error in AI scoring; keeping transaction UNDER_ANALYSIS", ex);
        }
        return Optional.empty();
    }

    private Transaction resolve(UUID transactionId, Optional<RiskAssessment> assessment) {
        Transaction transaction = transactions.findById(transactionId)
                .orElseThrow(() -> new IllegalStateException("Transaction not found: " + transactionId));
        LocalDateTime now = now();

        if (transaction.getStatus() != TransactionStatus.UNDER_ANALYSIS) {
            log.info("Transaction {} already resolved as {}; discarding AI outcome", transactionId, transaction.getStatus());
            metrics.aiOutcomeDiscarded();
            return transaction;
        }

        if (assessment.isEmpty()) {
            audits.save(RiskAssessmentAudit.aiFallback(transactionId, transaction.getStatus(), REASON_AI_UNAVAILABLE, now));
            metrics.decisionRecorded(DecisionSource.AI_FALLBACK, transaction.getStatus());
            return transaction;
        }

        RiskAssessment result = assessment.get();
        TransactionStatus finalStatus = aiPolicy.decide(result);
        transaction.applyRiskAssessment(result.score(), finalStatus); // @Version protege no commit
        audits.save(RiskAssessmentAudit.ai(transactionId, finalStatus, result, now));
        metrics.decisionRecorded(DecisionSource.AI, finalStatus);

        log.info("Transaction resolved by AI: id={}, status={}, level={}", transactionId, finalStatus, result.level());
        return transaction;
    }

    /**
     * Instante atual em UTC, truncado para microssegundos (a precisão do banco): o valor devolvido na criação
     * é idêntico ao que será lido depois do banco.
     */
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    // ===== Idempotência =====

    private Optional<ProcessingResult> findReplay(String key, String fingerprint) {
        return Objects.requireNonNull(readTx.execute(status ->
                idempotencyRecords.findById(key).map(record -> {
                    if (!record.getFingerprint().equals(fingerprint)) {
                        throw new IdempotencyKeyConflictException();
                    }
                    Transaction transaction = transactions.findById(record.getTransactionId())
                            .orElseThrow(() -> new IllegalStateException("Idempotency record without transaction"));
                    return ProcessingResult.replayed(TransactionResponseDTO.from(transaction));
                })));
    }

    @Nullable
    private static String validateKey(@Nullable String key) {
        if (key == null) {
            return null;
        }
        if (!IDEMPOTENCY_KEY_FORMAT.matcher(key).matches()) {
            throw new InvalidIdempotencyKeyException();
        }
        return key;
    }

    /** SHA-256 de uma forma canônica do payload (10.0 e 10.00 geram a mesma impressão digital). */
    static String fingerprint(TransactionRequestDTO request) {
        String canonical = request.payerId() + "|" + request.payeeId() + "|"
                + request.amount().stripTrailingZeros().toPlainString() + "|" + request.transactionType();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }
}