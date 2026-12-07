package br.com.auditpay.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Registro imutável (append-only) de cada decisão tomada sobre uma transação.
 * <p>
 * Guarda só códigos e números, nunca texto livre nem dados pessoais. Todos os campos são
 * {@code updatable = false}: a trilha de auditoria não é reescrita.
 */
@Entity
@Table(name = "risk_assessment_audit",
        indexes = @Index(name = "idx_audit_transaction_id", columnList = "transaction_id"))
public class RiskAssessmentAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision_source", nullable = false, updatable = false, length = 20)
    private DecisionSource decisionSource;

    @Enumerated(EnumType.STRING)
    @Column(name = "resulting_status", nullable = false, updatable = false, length = 20)
    private TransactionStatus resultingStatus;

    @Column(name = "risk_score", updatable = false)
    private Double riskScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "risk_level", updatable = false, length = 10)
    private RiskLevel riskLevel;

    /** Códigos separados por vírgula (ex.: {@code HIGH_AMOUNT,UNUSUAL_HOUR}). */
    @Column(nullable = false, updatable = false, length = 500)
    private String reasons;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Quem decidiu: o {@code sub} do token do analista. Só nas revisões manuais. */
    @Column(name = "decided_by", updatable = false, length = MAX_DECIDED_BY_LENGTH)
    private String decidedBy;

    protected RiskAssessmentAudit() {
    }

    private RiskAssessmentAudit(UUID transactionId, DecisionSource source, TransactionStatus status,
                                Double score, RiskLevel level, String reasons, LocalDateTime createdAt) {
        this.transactionId = Objects.requireNonNull(transactionId, "transactionId must not be null");
        this.decisionSource = Objects.requireNonNull(source, "source must not be null");
        this.resultingStatus = Objects.requireNonNull(status, "status must not be null");
        this.riskScore = score;
        this.riskLevel = level;
        this.reasons = Objects.requireNonNull(reasons, "reasons must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    /** Decisão das regras duras. {@code reasonCode} é o código estável do motor de regras. */
    public static RiskAssessmentAudit hardRules(UUID transactionId, TransactionStatus status,
                                                String reasonCode, LocalDateTime at) {
        return new RiskAssessmentAudit(transactionId, DecisionSource.HARD_RULES, status, null, null, reasonCode, at);
    }

    /** Decisão baseada na pontuação da IA. */
    public static RiskAssessmentAudit ai(UUID transactionId, TransactionStatus status,
                                         RiskAssessment assessment, LocalDateTime at) {
        String reasons = assessment.reasons().stream().map(Enum::name).collect(Collectors.joining(","));
        return new RiskAssessmentAudit(transactionId, DecisionSource.AI, status,
                assessment.score(), assessment.level(), reasons, at);
    }

    /** A IA não pôde decidir; a transação permanece no status atual para análise humana. */
    public static RiskAssessmentAudit aiFallback(UUID transactionId, TransactionStatus status,
                                                 String reasonCode, LocalDateTime at) {
        return new RiskAssessmentAudit(transactionId, DecisionSource.AI_FALLBACK, status, null, null, reasonCode, at);
    }

    /** Código de motivo registrado para decisões de analistas. */
    public static final String REASON_ANALYST_DECISION = "ANALYST_DECISION";

    /** Tamanho máximo do identificador do analista (coluna {@code decided_by}). */
    public static final int MAX_DECIDED_BY_LENGTH = 255;

    /**
     * Decisão de um analista humano, sempre com a identificação de quem decidiu.
     *
     * @throws IllegalArgumentException se {@code analystId} for vazio ou longo demais
     */
    public static RiskAssessmentAudit manualReview(UUID transactionId, TransactionStatus status, String analystId,
                                                   LocalDateTime at) {
        if (analystId == null || analystId.isBlank() || analystId.length() > MAX_DECIDED_BY_LENGTH) {
            throw new IllegalArgumentException("A manual review must identify the analyst (1 to "
                    + MAX_DECIDED_BY_LENGTH + " characters)");
        }
        RiskAssessmentAudit audit = new RiskAssessmentAudit(transactionId, DecisionSource.MANUAL_REVIEW, status,
                null, null, REASON_ANALYST_DECISION, at);
        audit.decidedBy = analystId;
        return audit;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public DecisionSource getDecisionSource() {
        return decisionSource;
    }

    public TransactionStatus getResultingStatus() {
        return resultingStatus;
    }

    public Double getRiskScore() {
        return riskScore;
    }

    public RiskLevel getRiskLevel() {
        return riskLevel;
    }

    public String getReasons() {
        return reasons;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public String getDecidedBy() {
        return decidedBy;
    }
}