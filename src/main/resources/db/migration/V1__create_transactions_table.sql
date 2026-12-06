-- Etapa 1: transações submetidas à análise de risco.
-- O Hibernate roda com ddl-auto=validate: este esquema precisa bater com a entidade Transaction.

CREATE TABLE transactions (
    id               UUID           NOT NULL,
    payer_id         UUID           NOT NULL,
    payee_id         UUID           NOT NULL,
    amount           NUMERIC(19, 2) NOT NULL,
    transaction_type VARCHAR(20)    NOT NULL,
    status           VARCHAR(20)    NOT NULL,
    risk_score       DOUBLE PRECISION,
    version          BIGINT         NOT NULL,
    created_at       TIMESTAMP      NOT NULL,
    CONSTRAINT pk_transactions PRIMARY KEY (id),
    CONSTRAINT ck_transactions_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_transactions_distinct_parties CHECK (payer_id <> payee_id),
    CONSTRAINT ck_transactions_type CHECK (transaction_type IN ('PIX', 'CREDIT_CARD')),
    CONSTRAINT ck_transactions_status CHECK (status IN ('APPROVED', 'REJECTED', 'UNDER_ANALYSIS'))
);

CREATE INDEX idx_transactions_payer_id ON transactions (payer_id);
CREATE INDEX idx_transactions_status ON transactions (status);
CREATE INDEX idx_transactions_created_at ON transactions (created_at);
