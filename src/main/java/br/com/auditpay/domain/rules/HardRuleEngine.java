package br.com.auditpay.domain.rules;

import br.com.auditpay.domain.model.PayerActivity;
import br.com.auditpay.domain.model.TransactionStatus;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Regras duras (determinísticas) de risco, avaliadas antes de qualquer modelo de IA.
 * <p>
 * Ordem de avaliação (a primeira regra que casar decide):
 * <ol>
 *   <li>valor acima do limite máximo por transação: {@code REJECTED};</li>
 *   <li>soma das últimas 24h do pagador mais o valor atual acima do limite diário: {@code REJECTED};</li>
 *   <li>valor acima do limiar de análise: {@code UNDER_ANALYSIS};</li>
 *   <li>caso contrário: {@code APPROVED}.</li>
 * </ol>
 * Comparações estritas ("maior que"): valores exatamente iguais aos limites são aceitos.
 * <p>
 * Classe de domínio pura, sem dependência do Spring.
 */
public final class HardRuleEngine {

    public static final String REASON_LIMIT_EXCEEDED = "AMOUNT_EXCEEDS_LIMIT";
    public static final String REASON_DAILY_LIMIT_EXCEEDED = "DAILY_LIMIT_EXCEEDED";
    public static final String REASON_ABOVE_ANALYSIS_THRESHOLD = "AMOUNT_ABOVE_ANALYSIS_THRESHOLD";
    public static final String REASON_WITHIN_LIMITS = "WITHIN_LIMITS";

    private final BigDecimal analysisThreshold;
    private final BigDecimal hardLimit;
    private final BigDecimal dailyLimit;

    /**
     * @param analysisThreshold valor acima do qual (exclusive) a transação exige análise
     * @param hardLimit         valor máximo (inclusive) por transação
     * @param dailyLimit        soma máxima (inclusive) por pagador na janela de 24h, incluindo a transação atual
     */
    public HardRuleEngine(BigDecimal analysisThreshold, BigDecimal hardLimit, BigDecimal dailyLimit) {
        this.analysisThreshold = Objects.requireNonNull(analysisThreshold, "analysisThreshold must not be null");
        this.hardLimit = Objects.requireNonNull(hardLimit, "hardLimit must not be null");
        this.dailyLimit = Objects.requireNonNull(dailyLimit, "dailyLimit must not be null");

        if (hardLimit.compareTo(analysisThreshold) < 0) {
            throw new IllegalArgumentException("hardLimit must be greater than or equal to analysisThreshold");
        }
        if (dailyLimit.compareTo(hardLimit) < 0) {
            throw new IllegalArgumentException("dailyLimit must be greater than or equal to hardLimit");
        }
    }

    /**
     * @param amount   valor da transação atual
     * @param activity atividade do pagador nas últimas 24h (transações não rejeitadas), sem a atual
     */
    public RiskDecision evaluate(BigDecimal amount, PayerActivity activity) {
        Objects.requireNonNull(amount, "amount must not be null");
        Objects.requireNonNull(activity, "activity must not be null");

        if (amount.compareTo(hardLimit) > 0) {
            return new RiskDecision(TransactionStatus.REJECTED, REASON_LIMIT_EXCEEDED);
        }
        if (activity.totalAmount().add(amount).compareTo(dailyLimit) > 0) {
            return new RiskDecision(TransactionStatus.REJECTED, REASON_DAILY_LIMIT_EXCEEDED);
        }
        if (amount.compareTo(analysisThreshold) > 0) {
            return new RiskDecision(TransactionStatus.UNDER_ANALYSIS, REASON_ABOVE_ANALYSIS_THRESHOLD);
        }
        return new RiskDecision(TransactionStatus.APPROVED, REASON_WITHIN_LIMITS);
    }
}