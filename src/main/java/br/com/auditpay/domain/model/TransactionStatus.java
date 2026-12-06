package br.com.auditpay.domain.model;

/** Resultado da análise de risco de uma transação. */
public enum TransactionStatus {
    /** Aprovada automaticamente pelas regras. */
    APPROVED,
    /** Rejeitada pelas regras duras (ex.: limite excedido). */
    REJECTED,
    /** Retida para análise de risco adicional (regras de IA ou revisão humana). */
    UNDER_ANALYSIS
}