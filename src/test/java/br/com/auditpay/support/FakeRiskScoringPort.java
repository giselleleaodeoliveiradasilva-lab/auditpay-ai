package br.com.auditpay.support;

import br.com.auditpay.domain.model.RiskAssessment;
import br.com.auditpay.domain.model.RiskLevel;
import br.com.auditpay.domain.model.RiskReason;
import br.com.auditpay.domain.port.RiskAssessmentRequest;
import br.com.auditpay.domain.port.RiskScoringPort;
import br.com.auditpay.domain.port.RiskScoringUnavailableException;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Fake determinístico da porta de pontuação: sem rede, sem modelo, sem aleatoriedade.
 * Por padrão está "indisponível", como a IA desligada.
 */
public class FakeRiskScoringPort implements RiskScoringPort {

    private volatile Function<RiskAssessmentRequest, RiskAssessment> behaviour;
    private final List<RiskAssessmentRequest> requests = new CopyOnWriteArrayList<>();

    public FakeRiskScoringPort() {
        reset();
    }

    @Override
    public RiskAssessment assess(RiskAssessmentRequest request) {
        requests.add(request);
        return behaviour.apply(request);
    }

    public void willScore(double score, RiskLevel level, RiskReason... reasons) {
        RiskAssessment assessment = new RiskAssessment(score, level, List.of(reasons));
        behaviour = request -> assessment;
    }

    public void willFailWith(RuntimeException exception) {
        behaviour = request -> {
            throw exception;
        };
    }

    public void reset() {
        requests.clear();
        willFailWith(new RiskScoringUnavailableException("fake: unavailable"));
    }

    public List<RiskAssessmentRequest> requests() {
        return List.copyOf(requests);
    }
}
