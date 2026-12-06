package br.com.auditpay.domain.model;

/** Quem tomou (ou tentou tomar) uma decisão sobre a transação. */
public enum DecisionSource {
    /** Regras determinísticas (limites). */
    HARD_RULES,
    /** Motor de pontuação por IA. */
    AI,
    /** A IA falhou, expirou ou respondeu algo inválido: a transação segue para análise humana. */
    AI_FALLBACK,
    /** Decisão de um analista humano sobre uma transação em análise. */
    MANUAL_REVIEW
}