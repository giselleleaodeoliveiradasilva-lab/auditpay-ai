package br.com.auditpay.dto;

import br.com.auditpay.domain.model.TransactionStatus;

/** Decisões possíveis de um analista: aprovar ou rejeitar (nunca manter em análise). */
public enum ReviewDecision {
    APPROVED(TransactionStatus.APPROVED),
    REJECTED(TransactionStatus.REJECTED);

    private final TransactionStatus status;

    ReviewDecision(TransactionStatus status) {
        this.status = status;
    }

    public TransactionStatus toStatus() {
        return status;
    }
}
