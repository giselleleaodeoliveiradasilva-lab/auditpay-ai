package br.com.auditpay.exception;

import br.com.auditpay.domain.model.TransactionStatus;

import java.util.UUID;

/** Revisão manual de uma transação que não está mais em análise (HTTP 409). */
public class TransactionAlreadyResolvedException extends RuntimeException {

    public TransactionAlreadyResolvedException(UUID id, TransactionStatus currentStatus) {
        super("A transação " + id + " já foi decidida (" + currentStatus + ") e não está mais em análise.");
    }
}
