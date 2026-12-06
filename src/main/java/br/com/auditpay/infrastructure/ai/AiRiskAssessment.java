package br.com.auditpay.infrastructure.ai;

import br.com.auditpay.domain.model.RiskLevel;
import br.com.auditpay.domain.model.RiskReason;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/**
 * Esquema da saída estruturada pedida ao modelo (o Spring AI gera o JSON Schema a partir deste record).
 */
public record AiRiskAssessment(
        @JsonPropertyDescription("Fraud risk score from 0 (no risk) to 100 (almost certain fraud)")
        Double score,
        @JsonPropertyDescription("LOW for scores below 30, MEDIUM from 30 to 79, HIGH from 80")
        RiskLevel level,
        @JsonPropertyDescription("Between 1 and 5 reason codes that justify the score")
        List<RiskReason> reasons) {
}