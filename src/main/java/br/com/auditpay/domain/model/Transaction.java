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
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Transação financeira submetida à análise de risco.
 *
 * <p>
 * Decisões de projeto:
 * <ul>
 *   <li><b>Sem setters:</b> o estado só nasce pela factory {@link #create}, que valida as invariantes.</li>
 *   <li><b>{@code @Version}:</b> controle de concorrência otimista; atualizações simultâneas
 *       (por exemplo, o motor de IA e um analista humano) não se sobrescrevem silenciosamente.</li>
 *   <li><b>Campos imutáveis</b> ({@code updatable = false}): partes, valor, tipo e data de criação nunca mudam.</li>
 *   <li><b>{@code riskScore}</b> é nulo até que o motor de pontuação (Etapa 2) o preencha.</li>
 * </ul>
 */
@Entity
@Table(name = "transactions", indexes = {
        @Index(name = "idx_transactions_payer_id", columnList = "payer_id"),
        @Index(name = "idx_transactions_status", columnList = "status"),
        @Index(name = "idx_transactions_created_at", columnList = "created_at")
})
public class Transaction {

    private static final int AMOUNT_SCALE = 2;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "payer_id", nullable = false, updatable = false)
    private UUID payerId;

    @Column(name = "payee_id", nullable = false, updatable = false)
    private UUID payeeId;

    @Column(nullable = false, updatable = false, precision = 19, scale = AMOUNT_SCALE)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, updatable = false, length = 20)
    private TransactionType transactionType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionStatus status;

    @Column(name = "risk_score")
    private Double riskScore;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Exigido pelo JPA. Não use diretamente. */
    protected Transaction() {
    }

    /**
     * Cria uma transação já com o status decidido pelas regras de risco.
     *
     * @param createdAt instante de criação, fornecido por um {@link java.time.Clock}
     *                  para que o comportamento seja determinístico em testes
     * @throws NullPointerException     se algum argumento obrigatório for nulo
     * @throws IllegalArgumentException se o valor não for positivo, tiver mais de 2 casas decimais
     *                                  ou se pagador e recebedor forem a mesma parte
     */
    public static Transaction create(UUID payerId,
                                     UUID payeeId,
                                     BigDecimal amount,
                                     TransactionType transactionType,
                                     TransactionStatus status,
                                     LocalDateTime createdAt) {
        Objects.requireNonNull(payerId, "payerId must not be null");
        Objects.requireNonNull(payeeId, "payeeId must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        Objects.requireNonNull(transactionType, "transactionType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");

        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (payerId.equals(payeeId)) {
            throw new IllegalArgumentException("payer and payee must be different parties");
        }

        Transaction transaction = new Transaction();
        transaction.payerId = payerId;
        transaction.payeeId = payeeId;
        transaction.amount = normalize(amount);
        transaction.transactionType = transactionType;
        transaction.status = status;
        transaction.createdAt = createdAt;
        return transaction;
    }

    /**
     * Aplica o resultado da pontuação de risco. Só uma transação {@code UNDER_ANALYSIS} pode ser resolvida:
     * decisões já tomadas (por regra, por IA ou por um analista) não são sobrescritas.
     * A gravação é protegida pelo {@code @Version}: se outra decisão foi gravada antes, a atualização falha.
     *
     * @throws IllegalStateException    se a transação não estiver em análise
     * @throws IllegalArgumentException se a nota estiver fora de 0 a 100
     */
    public void applyRiskAssessment(double score, TransactionStatus newStatus) {
        Objects.requireNonNull(newStatus, "newStatus must not be null");
        if (status != TransactionStatus.UNDER_ANALYSIS) {
            throw new IllegalStateException("Only a transaction under analysis can receive a risk assessment");
        }
        if (Double.isNaN(score) || score < 0.0 || score > 100.0) {
            throw new IllegalArgumentException("score must be between 0 and 100");
        }
        this.riskScore = score;
        this.status = newStatus;
    }

    /**
     * Decisão de um analista humano. Só uma transação {@code UNDER_ANALYSIS} pode ser resolvida, e só para
     * {@code APPROVED} ou {@code REJECTED}; a nota da IA, se houver, é preservada como histórico.
     * A gravação é protegida pelo {@code @Version}, como a decisão da IA.
     *
     * @throws IllegalStateException    se a transação não estiver em análise
     * @throws IllegalArgumentException se a decisão não for APPROVED nem REJECTED
     */
    public void resolveManually(TransactionStatus decision) {
        Objects.requireNonNull(decision, "decision must not be null");
        if (status != TransactionStatus.UNDER_ANALYSIS) {
            throw new IllegalStateException("Only a transaction under analysis can be reviewed");
        }
        if (decision == TransactionStatus.UNDER_ANALYSIS) {
            throw new IllegalArgumentException("A manual review must approve or reject the transaction");
        }
        this.status = decision;
    }

    /** Garante escala 2 (5000 e 5000.00 viram o mesmo valor) e recusa casas decimais excedentes. */
    private static BigDecimal normalize(BigDecimal amount) {
        try {
            return amount.setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("amount must have at most 2 decimal places", ex);
        }
    }

    // ===== Getters (sem setters: o estado só muda por comportamento de domínio) =====

    public UUID getId() {
        return id;
    }

    public UUID getPayerId() {
        return payerId;
    }

    public UUID getPayeeId() {
        return payeeId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public TransactionType getTransactionType() {
        return transactionType;
    }

    public TransactionStatus getStatus() {
        return status;
    }

    public Double getRiskScore() {
        return riskScore;
    }

    public Long getVersion() {
        return version;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    // ===== Identidade: baseada no id (seguro com proxies do Hibernate) =====

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Transaction other)) {
            return false;
        }
        return id != null && id.equals(other.getId());
    }

    @Override
    public int hashCode() {
        return Transaction.class.hashCode();
    }

    /** Não inclui valores nem partes: dados financeiros não devem ir para logs. */
    @Override
    public String toString() {
        return "Transaction{id=" + id + ", type=" + transactionType + ", status=" + status + "}";
    }
}