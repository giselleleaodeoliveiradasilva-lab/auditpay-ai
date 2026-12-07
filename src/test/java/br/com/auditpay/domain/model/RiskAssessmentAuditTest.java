package br.com.auditpay.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RiskAssessmentAuditTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 20, 12, 0);

    @Test
    @DisplayName("revisão manual registra quem decidiu; decisões automáticas não têm analista")
    void recordsAnalyst() {
        UUID id = UUID.randomUUID();

        assertThat(RiskAssessmentAudit.manualReview(id, TransactionStatus.APPROVED, "analista-maria", NOW)
                .getDecidedBy()).isEqualTo("analista-maria");
        assertThat(RiskAssessmentAudit.hardRules(id, TransactionStatus.APPROVED, "WITHIN_LIMITS", NOW)
                .getDecidedBy()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    @DisplayName("revisão manual sem analista identificado é recusada")
    void requiresAnalyst(String analyst) {
        assertThatThrownBy(() -> RiskAssessmentAudit.manualReview(UUID.randomUUID(), TransactionStatus.APPROVED,
                analyst, NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("identificador do analista maior que a coluna é recusado (não é truncado em silêncio)")
    void rejectsTooLongAnalyst() {
        String tooLong = "a".repeat(RiskAssessmentAudit.MAX_DECIDED_BY_LENGTH + 1);

        assertThatThrownBy(() -> RiskAssessmentAudit.manualReview(UUID.randomUUID(), TransactionStatus.APPROVED,
                tooLong, NOW)).isInstanceOf(IllegalArgumentException.class);
    }
}
