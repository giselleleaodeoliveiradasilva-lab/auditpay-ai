package br.com.auditpay.infrastructure.ai;

import br.com.auditpay.domain.model.RiskAssessment;
import br.com.auditpay.domain.port.RiskAssessmentRequest;
import br.com.auditpay.domain.port.RiskScoringPort;
import br.com.auditpay.domain.port.RiskScoringUnavailableException;

/**
 * Usado quando nenhum modelo de IA está configurado: nunca pontua, então toda transação da zona
 * cinzenta permanece em {@code UNDER_ANALYSIS} para análise humana. Falha fechada, nunca aberta.
 */
public final class DisabledRiskScoringAdapter implements RiskScoringPort {

    @Override
    public RiskAssessment assess(RiskAssessmentRequest request) {
        throw new RiskScoringUnavailableException("AI scoring is disabled");
    }
}
