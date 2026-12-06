package br.com.auditpay.domain.model;

/**
 * Motivos permitidos para uma pontuação de risco.
 * <p>
 * Lista fechada de propósito: o modelo escolhe códigos, não escreve texto. Isso elimina texto livre
 * (e com ele injeção de prompt em logs/auditoria) e deixa os motivos agregáveis em métricas.
 */
public enum RiskReason {
    HIGH_AMOUNT,
    AMOUNT_NEAR_LIMIT,
    UNUSUAL_HOUR,
    HIGH_VELOCITY,
    HIGH_CUMULATIVE_AMOUNT,
    ROUND_AMOUNT,
    NO_RISK_SIGNALS
}