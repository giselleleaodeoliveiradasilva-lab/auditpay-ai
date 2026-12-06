package br.com.auditpay.service;

import br.com.auditpay.dto.TransactionResponseDTO;

/**
 * Resultado do processamento.
 *
 * @param transaction estado atual da transação
 * @param replayed    {@code true} se a resposta veio de uma execução anterior da mesma Idempotency-Key
 */
public record ProcessingResult(TransactionResponseDTO transaction, boolean replayed) {

    public static ProcessingResult created(TransactionResponseDTO transaction) {
        return new ProcessingResult(transaction, false);
    }

    public static ProcessingResult replayed(TransactionResponseDTO transaction) {
        return new ProcessingResult(transaction, true);
    }
}