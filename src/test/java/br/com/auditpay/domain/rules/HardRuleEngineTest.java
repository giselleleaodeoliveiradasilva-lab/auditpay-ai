package br.com.auditpay.domain.rules;

import br.com.auditpay.domain.model.PayerActivity;
import br.com.auditpay.domain.model.TransactionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HardRuleEngineTest {

    private final HardRuleEngine engine = new HardRuleEngine(
            new BigDecimal("5000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00"));

    private static PayerActivity activity(long count, String total) {
        return new PayerActivity(count, new BigDecimal(total));
    }

    @ParameterizedTest(name = "valor {0} => {1}")
    @DisplayName("sem histórico: classifica pelos limites, com fronteiras estritas (maior que)")
    @CsvSource({
            "0.01,      APPROVED",
            "100.00,    APPROVED",
            "5000.00,   APPROVED",        // igual ao limiar: ainda aprovada
            "5000.01,   UNDER_ANALYSIS",  // logo acima do limiar
            "20000.00,  UNDER_ANALYSIS",
            "50000.00,  UNDER_ANALYSIS",  // igual ao limite máximo: ainda aceita
            "50000.01,  REJECTED",        // logo acima do limite máximo
            "999999.99, REJECTED"
    })
    void classifiesByAmount(String amount, TransactionStatus expected) {
        assertThat(engine.evaluate(new BigDecimal(amount), PayerActivity.none()).status()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "acumulado {0} + valor {1} => {2}")
    @DisplayName("limite acumulado de 24h: a soma com a transação atual não pode passar do limite diário")
    @CsvSource({
            "95000.00, 5000.00,  APPROVED",        // soma = 100000.00: exatamente no limite, aceita
            "95000.00, 5000.01,  REJECTED",        // soma passa do limite
            "60000.00, 40000.00, UNDER_ANALYSIS",  // soma no limite, valor acima do limiar
            "99999.99, 0.02,     REJECTED"
    })
    void appliesDailyLimit(String previousTotal, String amount, TransactionStatus expected) {
        RiskDecision decision = engine.evaluate(new BigDecimal(amount), activity(3, previousTotal));
        assertThat(decision.status()).isEqualTo(expected);
        if (expected == TransactionStatus.REJECTED) {
            assertThat(decision.reasonCode()).isEqualTo(HardRuleEngine.REASON_DAILY_LIMIT_EXCEEDED);
        }
    }

    @Test
    @DisplayName("limite por transação tem precedência sobre o limite diário")
    void perTransactionLimitWinsOverDailyLimit() {
        RiskDecision decision = engine.evaluate(new BigDecimal("60000.00"), activity(1, "90000.00"));
        assertThat(decision.reasonCode()).isEqualTo(HardRuleEngine.REASON_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("informa um código de motivo estável para cada decisão")
    void exposesReasonCodes() {
        assertThat(engine.evaluate(new BigDecimal("10.00"), PayerActivity.none()).reasonCode())
                .isEqualTo(HardRuleEngine.REASON_WITHIN_LIMITS);
        assertThat(engine.evaluate(new BigDecimal("6000.00"), PayerActivity.none()).reasonCode())
                .isEqualTo(HardRuleEngine.REASON_ABOVE_ANALYSIS_THRESHOLD);
        assertThat(engine.evaluate(new BigDecimal("60000.00"), PayerActivity.none()).reasonCode())
                .isEqualTo(HardRuleEngine.REASON_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("falha rápido com configuração incoerente")
    void rejectsInconsistentConfiguration() {
        assertThatThrownBy(() -> new HardRuleEngine(
                new BigDecimal("5000"), new BigDecimal("1000"), new BigDecimal("100000")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HardRuleEngine(
                new BigDecimal("5000"), new BigDecimal("50000"), new BigDecimal("40000")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("rejeita argumentos nulos")
    void rejectsNulls() {
        assertThatThrownBy(() -> engine.evaluate(null, PayerActivity.none())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> engine.evaluate(BigDecimal.TEN, null)).isInstanceOf(NullPointerException.class);
    }
}
