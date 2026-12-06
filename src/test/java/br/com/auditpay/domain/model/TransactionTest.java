package br.com.auditpay.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionTest {

    private static Transaction transaction(TransactionStatus status) {
        return Transaction.create(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("6000.00"),
                TransactionType.PIX, status, LocalDateTime.of(2026, 10, 20, 12, 0));
    }

    @ParameterizedTest
    @DisplayName("revisão manual decide uma transação em análise")
    @EnumSource(value = TransactionStatus.class, names = {"APPROVED", "REJECTED"})
    void resolvesUnderAnalysis(TransactionStatus decision) {
        Transaction transaction = transaction(TransactionStatus.UNDER_ANALYSIS);

        transaction.resolveManually(decision);

        assertThat(transaction.getStatus()).isEqualTo(decision);
    }

    @Test
    @DisplayName("revisão manual preserva a nota da IA")
    void keepsRiskScore() {
        Transaction transaction = transaction(TransactionStatus.UNDER_ANALYSIS);
        transaction.applyRiskAssessment(55, TransactionStatus.UNDER_ANALYSIS);

        transaction.resolveManually(TransactionStatus.REJECTED);

        assertThat(transaction.getRiskScore()).isEqualTo(55.0);
    }

    @ParameterizedTest
    @DisplayName("decisões já tomadas não são reescritas")
    @EnumSource(value = TransactionStatus.class, names = {"APPROVED", "REJECTED"})
    void doesNotOverwriteResolvedTransaction(TransactionStatus current) {
        Transaction transaction = transaction(current);

        assertThatThrownBy(() -> transaction.resolveManually(TransactionStatus.APPROVED))
                .isInstanceOf(IllegalStateException.class);
        assertThat(transaction.getStatus()).isEqualTo(current);
    }

    @Test
    @DisplayName("a revisão precisa aprovar ou rejeitar")
    void requiresFinalDecision() {
        Transaction transaction = transaction(TransactionStatus.UNDER_ANALYSIS);

        assertThatThrownBy(() -> transaction.resolveManually(TransactionStatus.UNDER_ANALYSIS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> transaction.resolveManually(null))
                .isInstanceOf(NullPointerException.class);
    }
}
