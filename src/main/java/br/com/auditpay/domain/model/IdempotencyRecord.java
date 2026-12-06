package br.com.auditpay.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Vínculo entre uma {@code Idempotency-Key} e a transação que ela criou.
 * <p>
 * A chave é a chave primária: o banco impede duas execuções simultâneas com a mesma chave.
 * O {@code @Version} faz o Spring Data tratar o registro como novo ({@code persist}); sem ele, uma chave
 * já existente viraria um {@code merge} silencioso e a proteção contra duplicidade se perderia.
 */
@Entity
@Table(name = "idempotency_records")
public class IdempotencyRecord {

    @Id
    @Column(name = "idempotency_key", length = 100, updatable = false)
    private String key;

    /** SHA-256 do payload: detecta a reutilização da chave com dados diferentes. */
    @Column(name = "request_fingerprint", nullable = false, updatable = false, length = 64)
    private String fingerprint;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected IdempotencyRecord() {
    }

    public static IdempotencyRecord create(String key, String fingerprint, UUID transactionId, LocalDateTime createdAt) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.key = Objects.requireNonNull(key, "key must not be null");
        record.fingerprint = Objects.requireNonNull(fingerprint, "fingerprint must not be null");
        record.transactionId = Objects.requireNonNull(transactionId, "transactionId must not be null");
        record.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        return record;
    }

    public String getKey() {
        return key;
    }

    public String getFingerprint() {
        return fingerprint;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
