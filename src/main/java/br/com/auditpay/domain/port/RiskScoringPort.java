package br.com.auditpay.domain.port;

import br.com.auditpay.domain.model.RiskAssessment;

/**
 * Porta de saída do domínio para qualquer motor de pontuação de risco (IA, modelo estatístico, serviço externo).
 * O domínio depende só desta interface; Spring AI e provedores ficam na infraestrutura.
 */
public interface RiskScoringPort {

    /**
     * @return avaliação válida (nota de 0 a 100, nível e motivos)
     * @throws RiskScoringUnavailableException se não houver avaliação utilizável
     */
    RiskAssessment assess(RiskAssessmentRequest request);
}