package br.com.auditpay.domain.rules;

import br.com.auditpay.domain.model.RiskAssessment;
import br.com.auditpay.domain.model.RiskLevel;
import br.com.auditpay.domain.model.RiskReason;
import br.com.auditpay.domain.model.TransactionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiDecisionPolicyTest {

    private final AiDecisionPolicy policy = new AiDecisionPolicy(30, 80);

    private static RiskAssessment score(double value) {
        return new RiskAssessment(value, RiskLevel.MEDIUM, List.of(RiskReason.HIGH_AMOUNT));
    }

    @ParameterizedTest(name = "nota {0} => {1}")
    @DisplayName("converte a nota em status, com fronteiras definidas")
    @CsvSource({
            "0,     APPROVED",
            "29.99, APPROVED",
            "30,    UNDER_ANALYSIS",  // approveBelow é exclusivo
            "79.99, UNDER_ANALYSIS",
            "80,    REJECTED",        // rejectAtOrAbove é inclusivo
            "100,   REJECTED"
    })
    void decidesByScore(double value, TransactionStatus expected) {
        assertThat(policy.decide(score(value))).isEqualTo(expected);
    }

    @Test
    @DisplayName("com approveBelow = 0 a IA nunca aprova sozinha")
    void zeroApproveBelowNeverApproves() {
        AiDecisionPolicy cautious = new AiDecisionPolicy(0, 80);
        assertThat(cautious.decide(score(0))).isEqualTo(TransactionStatus.UNDER_ANALYSIS);
    }

    @Test
    @DisplayName("falha rápido com limiares incoerentes")
    void rejectsInvalidThresholds() {
        assertThatThrownBy(() -> new AiDecisionPolicy(80, 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiDecisionPolicy(50, 50)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiDecisionPolicy(-1, 80)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiDecisionPolicy(30, 101)).isInstanceOf(IllegalArgumentException.class);
    }
}
