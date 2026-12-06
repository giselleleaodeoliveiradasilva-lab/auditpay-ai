package br.com.auditpay.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RiskAssessmentTest {

    @ParameterizedTest
    @DisplayName("recusa nota fora de 0 a 100 ou NaN")
    @ValueSource(doubles = {-0.01, 100.01, Double.NaN, Double.POSITIVE_INFINITY})
    void rejectsOutOfRangeScore(double score) {
        assertThatThrownBy(() -> new RiskAssessment(score, RiskLevel.LOW, List.of(RiskReason.NO_RISK_SIGNALS)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("exige nível e pelo menos um motivo")
    void requiresLevelAndReasons() {
        assertThatThrownBy(() -> new RiskAssessment(10, null, List.of(RiskReason.NO_RISK_SIGNALS)))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RiskAssessment(10, RiskLevel.LOW, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RiskAssessment(10, RiskLevel.LOW, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RiskAssessment(10, RiskLevel.LOW, Arrays.asList(null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("remove motivos repetidos e limita a quantidade")
    void normalizesReasons() {
        List<RiskReason> many = List.of(RiskReason.HIGH_AMOUNT, RiskReason.HIGH_AMOUNT, RiskReason.UNUSUAL_HOUR,
                RiskReason.HIGH_VELOCITY, RiskReason.ROUND_AMOUNT, RiskReason.AMOUNT_NEAR_LIMIT,
                RiskReason.HIGH_CUMULATIVE_AMOUNT);

        RiskAssessment assessment = new RiskAssessment(55, RiskLevel.MEDIUM, many);

        assertThat(assessment.reasons()).hasSize(RiskAssessment.MAX_REASONS).doesNotHaveDuplicates();
        assertThat(assessment.reasons()).startsWith(RiskReason.HIGH_AMOUNT, RiskReason.UNUSUAL_HOUR);
    }
}
