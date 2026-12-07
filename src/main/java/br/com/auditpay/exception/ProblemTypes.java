package br.com.auditpay.exception;

import java.net.URI;

/**
 * URIs estáveis dos tipos de problema (RFC 7807). Fazem parte do contrato público da API:
 * clientes podem tratar erros pelo {@code type}, então os valores não devem mudar.
 */
public final class ProblemTypes {

    private ProblemTypes() {
    }

    // ===== Etapa 1 =====
    public static final URI VALIDATION_ERROR = URI.create("urn:auditpay:problem:validation-error");
    public static final URI MALFORMED_REQUEST = URI.create("urn:auditpay:problem:malformed-request");
    public static final URI CONCURRENT_UPDATE = URI.create("urn:auditpay:problem:concurrent-update");
    public static final URI INTERNAL_ERROR = URI.create("urn:auditpay:problem:internal-error");
    /** Tipo genérico para erros HTTP do framework (405, 406, 415...). */
    public static final URI HTTP_ERROR = URI.create("urn:auditpay:problem:http-error");

    // ===== Etapa 2 =====
    public static final URI TRANSACTION_NOT_FOUND = URI.create("urn:auditpay:problem:transaction-not-found");
    public static final URI IDEMPOTENCY_KEY_REUSE = URI.create("urn:auditpay:problem:idempotency-key-reuse");
    public static final URI INVALID_IDEMPOTENCY_KEY = URI.create("urn:auditpay:problem:invalid-idempotency-key");
    public static final URI DATA_CONFLICT = URI.create("urn:auditpay:problem:data-conflict");
    public static final URI TRANSACTION_ALREADY_RESOLVED = URI.create("urn:auditpay:problem:transaction-already-resolved");
    public static final URI UNAUTHORIZED = URI.create("urn:auditpay:problem:unauthorized");
    public static final URI FORBIDDEN = URI.create("urn:auditpay:problem:forbidden");
}
