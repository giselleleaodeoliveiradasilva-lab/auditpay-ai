package br.com.auditpay.domain.rules;

import br.com.auditpay.domain.model.TransactionStatus;

/**
 * Resultado da avaliação das regras duras.
 *
 * @param status     destino da transação
 * @param reasonCode código estável do motivo (bom para logs, métricas e auditoria)
 */
public record RiskDecision(TransactionStatus status, String reasonCode) {
}