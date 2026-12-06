package br.com.auditpay.infrastructure.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Configuração da pontuação por IA ({@code auditpay.ai.*}).
 * <p>
 * Se a IA está ligada ou não é decidido pelo Spring AI ({@code spring.ai.model.chat}); estas propriedades
 * só definem o prazo da chamada e como a nota vira decisão.
 *
 * @param timeout         prazo máximo da chamada ao modelo; ao estourar, a transação fica em análise humana
 * @param approveBelow    nota abaixo da qual a IA aprova (0 = a IA nunca aprova sozinha)
 * @param rejectAtOrAbove nota a partir da qual a IA rejeita
 */
@Validated
@ConfigurationProperties(prefix = "auditpay.ai")
public record AiRiskProperties(
        @DefaultValue("10s")
        @NotNull
        Duration timeout,

        @DefaultValue("30")
        @DecimalMin("0") @DecimalMax("100")
        double approveBelow,

        @DefaultValue("80")
        @DecimalMin("0") @DecimalMax("100")
        double rejectAtOrAbove) {

    public AiRiskProperties {
        if (timeout != null && (timeout.isZero() || timeout.isNegative())) {
            throw new IllegalArgumentException("auditpay.ai.timeout must be positive");
        }
        if (approveBelow >= rejectAtOrAbove) {
            throw new IllegalArgumentException(
                    "auditpay.ai.approve-below must be lower than auditpay.ai.reject-at-or-above");
        }
    }
}
