package br.com.auditpay.domain.port;

/**
 * O motor de pontuação não conseguiu entregar uma avaliação utilizável: indisponível, tempo esgotado
 * ou resposta inválida. Quem chama deve manter a transação em análise humana (nunca aprová-la).
 * <p>
 * As mensagens são constantes e nunca incluem a resposta do modelo, para não vazar conteúdo não confiável aos logs.
 */
public class RiskScoringUnavailableException extends RuntimeException {

    public RiskScoringUnavailableException(String message) {
        super(message);
    }

    public RiskScoringUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}