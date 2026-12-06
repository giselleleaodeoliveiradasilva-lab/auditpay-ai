package br.com.auditpay.domain.port;

import br.com.auditpay.domain.model.TransactionType;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Atributos que o modelo de IA pode receber: o mínimo necessário para pontuar risco.
 * <p>
 * <b>Minimização de dados:</b> não há identificadores de pagador/recebedor nem texto livre.
 * Só tipo, valor, hora do dia (UTC) e o comportamento agregado do pagador nas últimas 24h.
 */
public record RiskAssessmentRequest(
        TransactionType transactionType,
        BigDecimal amount,
        int hourOfDayUtc,
        long payerTransactionsLast24h,
        BigDecimal payerTotalAmountLast24h) {

    public RiskAssessmentRequest {
        Objects.requireNonNull(transactionType, "transactionType must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        Objects.requireNonNull(payerTotalAmountLast24h, "payerTotalAmountLast24h must not be null");
        if (hourOfDayUtc < 0 || hourOfDayUtc > 23) {
            throw new IllegalArgumentException("hourOfDayUtc must be between 0 and 23");
        }
        if (payerTransactionsLast24h < 0 || amount.signum() < 0 || payerTotalAmountLast24h.signum() < 0) {
            throw new IllegalArgumentException("counts and amounts must not be negative");
        }
    }
}