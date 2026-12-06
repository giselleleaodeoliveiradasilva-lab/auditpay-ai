package br.com.auditpay.exception;

import java.util.UUID;

/** Transação inexistente (HTTP 404). */
public class TransactionNotFoundException extends RuntimeException {

    public TransactionNotFoundException(UUID id) {
        super("Transação não encontrada: " + id);
    }
}
