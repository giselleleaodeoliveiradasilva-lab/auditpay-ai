package br.com.auditpay.infrastructure.security;

/**
 * Escopos aceitos no claim {@code scope} do token, um por tipo de operação. O Spring Security os expõe como
 * autoridades com o prefixo {@code SCOPE_}.
 */
public final class Scopes {

    /** Submeter transações à análise (sistemas de pagamento). */
    public static final String WRITE = "transactions:write";
    /** Consultar transações e a fila de análise. */
    public static final String READ = "transactions:read";
    /** Decidir transações em análise (analistas). */
    public static final String REVIEW = "transactions:review";
    /** Ler a trilha de auditoria (auditoria e compliance). */
    public static final String AUDIT = "transactions:audit";
    /** Ler métricas e demais endpoints do Actuator (exceto health, que é aberto). */
    public static final String METRICS = "metrics:read";

    private Scopes() {
    }

    static String authority(String scope) {
        return "SCOPE_" + scope;
    }
}
