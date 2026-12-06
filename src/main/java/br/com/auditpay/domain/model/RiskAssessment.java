package br.com.auditpay.domain.model;

import java.util.List;
import java.util.Objects;

/**
 * Resultado validado de uma pontuação de risco.
 * <p>
 * O construtor rejeita qualquer valor fora do contrato (nota fora de 0 a 100, nível ausente, sem motivos).
 * Assim, uma resposta incoerente do modelo nunca vira decisão: o adaptador a trata como indisponibilidade.
 *
 * @param score   nota de 0 (sem risco) a 100 (risco máximo)
 * @param level   nível informado pelo modelo (informativo: a decisão usa a nota)
 * @param reasons de 1 a {@value #MAX_REASONS} códigos de motivo, sem repetição
 */
public record RiskAssessment(double score, RiskLevel level, List<RiskReason> reasons) {

    public static final int MAX_REASONS = 5;

    public RiskAssessment {
        if (Double.isNaN(score) || score < 0.0 || score > 100.0) {
            throw new IllegalArgumentException("score must be between 0 and 100");
        }
        Objects.requireNonNull(level, "level must not be null");
        reasons = reasons == null
                ? List.of()
                : reasons.stream().filter(Objects::nonNull).distinct().limit(MAX_REASONS).toList();
        if (reasons.isEmpty()) {
            throw new IllegalArgumentException("at least one reason is required");
        }
    }
}
