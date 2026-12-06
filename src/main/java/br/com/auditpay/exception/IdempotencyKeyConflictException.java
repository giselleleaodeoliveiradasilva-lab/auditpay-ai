package br.com.auditpay.exception;

/** A mesma Idempotency-Key foi reutilizada com um payload diferente (HTTP 422). */
public class IdempotencyKeyConflictException extends RuntimeException {

    public IdempotencyKeyConflictException() {
        super("A Idempotency-Key já foi usada com um payload diferente.");
    }
}