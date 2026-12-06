package br.com.auditpay.exception;

/** Idempotency-Key fora do formato aceito (HTTP 400). */
public class InvalidIdempotencyKeyException extends RuntimeException {

    public InvalidIdempotencyKeyException() {
        super("Idempotency-Key inválida: use de 1 a 100 caracteres entre letras, números, '.', '_', '-' e ':'.");
    }
}