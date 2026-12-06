-- Etapa 2: trilha de auditoria das decisões, idempotência e índice para a janela de 24h.

-- Consulta do limite acumulado: transações de um pagador em uma janela de tempo
CREATE INDEX idx_transactions_payer_created_at ON transactions (payer_id, created_at);

ALTER TABLE transactions
    ADD CONSTRAINT ck_transactions_risk_score CHECK (risk_score IS NULL OR (risk_score >= 0 AND risk_score <= 100));

-- Trilha append-only: cada decisão (regras duras, IA ou fallback) gera uma linha
CREATE TABLE risk_assessment_audit (
                                       id               UUID             NOT NULL,
                                       transaction_id   UUID             NOT NULL,
                                       decision_source  VARCHAR(20)      NOT NULL,
                                       resulting_status VARCHAR(20)      NOT NULL,
                                       risk_score       DOUBLE PRECISION,
                                       risk_level       VARCHAR(10),
                                       reasons          VARCHAR(500)     NOT NULL,
                                       created_at       TIMESTAMP        NOT NULL,
                                       CONSTRAINT pk_risk_assessment_audit PRIMARY KEY (id),
                                       CONSTRAINT fk_audit_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
                                       CONSTRAINT ck_audit_source CHECK (decision_source IN ('HARD_RULES', 'AI', 'AI_FALLBACK')),
                                       CONSTRAINT ck_audit_status CHECK (resulting_status IN ('APPROVED', 'REJECTED', 'UNDER_ANALYSIS')),
                                       CONSTRAINT ck_audit_level CHECK (risk_level IS NULL OR risk_level IN ('LOW', 'MEDIUM', 'HIGH')),
                                       CONSTRAINT ck_audit_score CHECK (risk_score IS NULL OR (risk_score >= 0 AND risk_score <= 100))
);

CREATE INDEX idx_audit_transaction_id ON risk_assessment_audit (transaction_id);

-- Idempotência: a chave primária garante, no banco, uma única execução por Idempotency-Key
CREATE TABLE idempotency_records (
                                     idempotency_key     VARCHAR(100) NOT NULL,
                                     request_fingerprint VARCHAR(64)  NOT NULL,
                                     transaction_id      UUID         NOT NULL,
                                     version             BIGINT       NOT NULL,
                                     created_at          TIMESTAMP    NOT NULL,
                                     CONSTRAINT pk_idempotency_records PRIMARY KEY (idempotency_key),
                                     CONSTRAINT fk_idempotency_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id)
);