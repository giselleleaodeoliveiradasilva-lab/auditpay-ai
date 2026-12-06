package br.com.auditpay.dto;

import br.com.auditpay.domain.model.Transaction;
import br.com.auditpay.domain.model.TransactionStatus;
import br.com.auditpay.domain.model.TransactionType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Representação pública de uma transação processada.
 * <p>
 * {@code riskScore} é omitido do JSON enquanto for nulo (antes da pontuação por IA).
 * {@code createdAt} é um instante em UTC, serializado em ISO-8601 com {@code Z} (ex.: {@code 2026-12-06T19:44:44.821384Z}).
 */
public record TransactionResponseDTO(
        UUID id,
        UUID payerId,
        UUID payeeId,
        BigDecimal amount,
        TransactionType transactionType,
        TransactionStatus status,
        Double riskScore,
        Instant createdAt
) {

    public static TransactionResponseDTO from(Transaction transaction) {
        return new TransactionResponseDTO(
                transaction.getId(),
                transaction.getPayerId(),
                transaction.getPayeeId(),
                transaction.getAmount(),
                transaction.getTransactionType(),
                transaction.getStatus(),
                transaction.getRiskScore(),
                transaction.getCreatedAt().toInstant(ZoneOffset.UTC)
        );
    }
}
