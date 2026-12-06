package br.com.auditpay.domain.model;

import java.math.BigDecimal;

/**
 * Atividade recente de um pagador (transações não rejeitadas em uma janela de tempo).
 * Também é a projeção do resultado da consulta agregada do repositório.
 *
 * @param transactionCount quantidade de transações (nulo vira 0)
 * @param totalAmount      soma dos valores (nulo vira zero)
 */
public record PayerActivity(Long transactionCount, BigDecimal totalAmount) {

    public PayerActivity {
        transactionCount = transactionCount == null ? 0L : transactionCount;
        totalAmount = totalAmount == null ? BigDecimal.ZERO : totalAmount;
    }

    public static PayerActivity none() {
        return new PayerActivity(0L, BigDecimal.ZERO);
    }
}