package br.com.auditpay.infrastructure.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;

/**
 * Limites das regras duras, configuráveis por ambiente ({@code auditpay.risk.*}).
 * Valores inválidos impedem a aplicação de subir (falha rápida).
 *
 * @param analysisThreshold valor acima do qual a transação vai para análise
 * @param hardLimit         valor máximo aceito por transação
 * @param dailyLimit        soma máxima por pagador na janela de 24h (incluindo a transação atual)
 */
@Validated
@ConfigurationProperties(prefix = "auditpay.risk")
public record RiskRulesProperties(
        @DefaultValue("5000.00")
        @NotNull @Positive
        BigDecimal analysisThreshold,

        @DefaultValue("50000.00")
        @NotNull @Positive
        BigDecimal hardLimit,

        @DefaultValue("100000.00")
        @NotNull @Positive
        BigDecimal dailyLimit) {

    public RiskRulesProperties {
        if (analysisThreshold != null && hardLimit != null && hardLimit.compareTo(analysisThreshold) < 0) {
            throw new IllegalArgumentException(
                    "auditpay.risk.hard-limit must be greater than or equal to auditpay.risk.analysis-threshold");
        }
        if (hardLimit != null && dailyLimit != null && dailyLimit.compareTo(hardLimit) < 0) {
            throw new IllegalArgumentException(
                    "auditpay.risk.daily-limit must be greater than or equal to hardLimit");
        }
    }
}