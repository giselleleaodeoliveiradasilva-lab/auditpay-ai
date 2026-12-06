package br.com.auditpay.infrastructure.config;

import br.com.auditpay.domain.rules.HardRuleEngine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Liga o domínio puro ({@link HardRuleEngine}) às propriedades de configuração. */
@Configuration
public class RiskRulesConfig {

    @Bean
    public HardRuleEngine hardRuleEngine(RiskRulesProperties properties) {
        return new HardRuleEngine(properties.analysisThreshold(), properties.hardLimit(), properties.dailyLimit());
    }
}