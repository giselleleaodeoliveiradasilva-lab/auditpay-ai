package br.com.auditpay.domain.rules;

import br.com.auditpay.domain.model.RiskAssessment;
import br.com.auditpay.domain.model.TransactionStatus;

/**
 * Converte a nota da IA em status final. A decisão usa a nota (numérica e validada), não o texto do modelo.
 * <ul>
 *   <li>nota abaixo de {@code approveBelow}: {@code APPROVED};</li>
 *   <li>nota a partir de {@code rejectAtOrAbove}: {@code REJECTED};</li>
 *   <li>entre as duas: {@code UNDER_ANALYSIS} (a nota é registrada e a decisão fica para um analista).</li>
 * </ul>
 * Com {@code approveBelow = 0} a IA nunca aprova sozinha: só pontua e rejeita ou escala.
 */
public final class AiDecisionPolicy {

    private final double approveBelow;
    private final double rejectAtOrAbove;

    public AiDecisionPolicy(double approveBelow, double rejectAtOrAbove) {
        if (approveBelow < 0 || rejectAtOrAbove > 100 || approveBelow >= rejectAtOrAbove) {
            throw new IllegalArgumentException("thresholds must satisfy 0 <= approveBelow < rejectAtOrAbove <= 100");
        }
        this.approveBelow = approveBelow;
        this.rejectAtOrAbove = rejectAtOrAbove;
    }

    public TransactionStatus decide(RiskAssessment assessment) {
        double score = assessment.score();
        if (score < approveBelow) {
            return TransactionStatus.APPROVED;
        }
        if (score >= rejectAtOrAbove) {
            return TransactionStatus.REJECTED;
        }
        return TransactionStatus.UNDER_ANALYSIS;
    }
}