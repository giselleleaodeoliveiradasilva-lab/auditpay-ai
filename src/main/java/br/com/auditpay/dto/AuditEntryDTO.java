package br.com.auditpay.dto;

import br.com.auditpay.domain.model.DecisionSource;
import br.com.auditpay.domain.model.RiskAssessmentAudit;
import br.com.auditpay.domain.model.RiskLevel;
import br.com.auditpay.domain.model.TransactionStatus;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

/**
 * Uma decisão da trilha de auditoria de uma transação.
 * <p>
 * Campos nulos são omitidos do JSON: {@code riskScore} e {@code riskLevel} só existem nas decisões da IA, e
 * {@code decidedBy} só nas revisões manuais.
 *
 * @param source          quem decidiu: HARD_RULES, AI, AI_FALLBACK ou MANUAL_REVIEW
 * @param resultingStatus status da transação depois desta decisão
 * @param riskScore       nota da IA (0 a 100)
 * @param riskLevel       nível de risco atribuído pela IA
 * @param reasons         códigos de motivo, de uma lista fechada
 * @param decidedBy       identificador do analista (o {@code sub} do token)
 * @param createdAt       instante da decisão, em UTC
 */
public record AuditEntryDTO(
        DecisionSource source,
        TransactionStatus resultingStatus,
        Double riskScore,
        RiskLevel riskLevel,
        List<String> reasons,
        String decidedBy,
        Instant createdAt
) {

    public static AuditEntryDTO from(RiskAssessmentAudit audit) {
        List<String> reasons = Arrays.stream(audit.getReasons().split(","))
                .map(String::strip)
                .filter(code -> !code.isEmpty())
                .toList();
        return new AuditEntryDTO(audit.getDecisionSource(), audit.getResultingStatus(), audit.getRiskScore(),
                audit.getRiskLevel(), reasons, audit.getDecidedBy(), audit.getCreatedAt().toInstant(ZoneOffset.UTC));
    }
}
