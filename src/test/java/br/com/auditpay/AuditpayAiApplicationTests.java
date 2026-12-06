package br.com.auditpay;

import br.com.auditpay.domain.port.RiskScoringPort;
import br.com.auditpay.infrastructure.ai.DisabledRiskScoringAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AuditpayAiApplicationTests {

    @Autowired
    private RiskScoringPort riskScoringPort;

    @Test
    @DisplayName("sobe sem chave de IA e, sem modelo configurado, usa o adaptador desligado (falha fechada)")
    void contextLoadsWithAiDisabledByDefault() {
        assertThat(riskScoringPort).isInstanceOf(DisabledRiskScoringAdapter.class);
    }
}
