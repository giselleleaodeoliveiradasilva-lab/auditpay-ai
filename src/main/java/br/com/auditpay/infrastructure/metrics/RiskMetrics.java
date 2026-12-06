package br.com.auditpay.infrastructure.metrics;

import br.com.auditpay.domain.model.DecisionSource;
import br.com.auditpay.domain.model.TransactionStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Locale;

/**
 * Métricas de negócio do motor de risco.
 * <p>
 * Só etiquetas de baixa cardinalidade e sem dados pessoais: fonte da decisão, status e resultado. Nunca
 * valores, ids de transação ou de pagador.
 * <ul>
 *   <li>{@code auditpay.decisions} (contador, {@code source}, {@code status}): cada decisão gravada na trilha
 *       de auditoria. Contada só depois do commit: um rollback não infla os números.</li>
 *   <li>{@code auditpay.ai.scoring} (timer, {@code outcome} = success | unavailable | error): latência e
 *       resultado de cada chamada à IA.</li>
 *   <li>{@code auditpay.ai.discarded} (contador): decisões da IA descartadas porque outra decisão (ex.: um
 *       analista) chegou antes.</li>
 *   <li>{@code auditpay.idempotency.replays} (contador): requisições respondidas pela {@code Idempotency-Key}
 *       sem processar de novo.</li>
 * </ul>
 */
@Component
public class RiskMetrics {

    public static final String DECISIONS = "auditpay.decisions";
    public static final String AI_SCORING = "auditpay.ai.scoring";
    public static final String AI_DISCARDED = "auditpay.ai.discarded";
    public static final String IDEMPOTENT_REPLAYS = "auditpay.idempotency.replays";

    /** Resultado de uma chamada à IA. */
    public enum AiOutcome {
        /** A IA respondeu uma avaliação válida. */
        SUCCESS,
        /** IA desligada, prazo estourado, recusa ou resposta inválida: fallback para análise humana. */
        UNAVAILABLE,
        /** Erro inesperado no adaptador: também cai no fallback. */
        ERROR
    }

    private final MeterRegistry registry;
    private final Counter aiDiscarded;
    private final Counter idempotentReplays;

    public RiskMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.aiDiscarded = Counter.builder(AI_DISCARDED)
                .description("Decisões da IA descartadas porque a transação já tinha sido decidida")
                .register(registry);
        this.idempotentReplays = Counter.builder(IDEMPOTENT_REPLAYS)
                .description("Requisições repetidas respondidas pela Idempotency-Key")
                .register(registry);
    }

    /**
     * Conta uma decisão depois do commit da transação corrente; fora de uma transação, conta na hora.
     */
    public void decisionRecorded(DecisionSource source, TransactionStatus status) {
        Runnable increment = () -> Counter.builder(DECISIONS)
                .description("Decisões gravadas na trilha de auditoria, por fonte e status")
                .tag("source", tagValue(source))
                .tag("status", tagValue(status))
                .register(registry)
                .increment();

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    increment.run();
                }
            });
        } else {
            increment.run();
        }
    }

    /** Inicia a medição de uma chamada à IA; encerre com {@link #stopAiCall}. */
    public Timer.Sample startAiCall() {
        return Timer.start(registry);
    }

    public void stopAiCall(Timer.Sample sample, AiOutcome outcome) {
        sample.stop(Timer.builder(AI_SCORING)
                .description("Latência e resultado das chamadas à IA")
                .tag("outcome", tagValue(outcome))
                .register(registry));
    }

    public void aiOutcomeDiscarded() {
        aiDiscarded.increment();
    }

    public void idempotentReplay() {
        idempotentReplays.increment();
    }

    private static String tagValue(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
