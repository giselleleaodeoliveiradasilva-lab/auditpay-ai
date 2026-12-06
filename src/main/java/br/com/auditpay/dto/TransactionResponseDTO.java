package br.com.auditpay.dto;

import br.com.auditpay.domain.model.Transaction;
import br.com.auditpay.domain.model.TransactionStatus;
import br.com.auditpay.domain.model.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Representação pública de uma transação processada.
 * <p>
 * {@code riskScore} é omitido do JSON enquanto for nulo (antes da pontuação por IA).
 */
public record TransactionResponseDTO(
        UUID id,
        UUID payerId,
        UUID payeeId,
        BigDecimal amount,
        TransactionType transactionType,
        TransactionStatus status,
        Double riskScore,
        LocalDateTime createdAt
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
                transaction.getCreatedAt()
        );
    }
}
