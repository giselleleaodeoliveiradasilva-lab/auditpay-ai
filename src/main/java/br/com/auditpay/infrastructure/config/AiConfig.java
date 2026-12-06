package br.com.auditpay.infrastructure.config;

import br.com.auditpay.domain.port.RiskScoringPort;
import br.com.auditpay.domain.rules.AiDecisionPolicy;
import br.com.auditpay.infrastructure.ai.DisabledRiskScoringAdapter;
import br.com.auditpay.infrastructure.ai.SpringAiRiskScoringAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Liga a porta de pontuação ao Spring AI.
 * <p>
 * Com um {@link ChatModel} configurado ({@code spring.ai.model.chat=anthropic} e a chave da API), usa o
 * adaptador real; sem ele, usa {@link DisabledRiskScoringAdapter}, que mantém a zona cinzenta em análise humana.
 */
@Configuration
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    @Bean
    public AiDecisionPolicy aiDecisionPolicy(AiRiskProperties properties) {
        return new AiDecisionPolicy(properties.approveBelow(), properties.rejectAtOrAbove());
    }

    @Bean
    public RiskScoringPort riskScoringPort(ObjectProvider<ChatModel> chatModel, AiRiskProperties properties) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            log.warn("No AI chat model configured: transactions under analysis will wait for human review");
            return new DisabledRiskScoringAdapter();
        }
        log.info("AI risk scoring enabled (timeout={})", properties.timeout());
        return new SpringAiRiskScoringAdapter(ChatClient.create(model), properties.timeout());
    }
}
