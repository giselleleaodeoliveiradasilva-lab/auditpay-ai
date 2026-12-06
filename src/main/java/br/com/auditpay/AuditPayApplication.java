package br.com.auditpay;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Ponto de entrada do AuditPay AI.
 * <p>
 * {@code @ConfigurationPropertiesScan} registra automaticamente os records anotados com
 * {@code @ConfigurationProperties} (ex.: {@code RiskRulesProperties}).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AuditPayApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuditPayApplication.class, args);
    }
}