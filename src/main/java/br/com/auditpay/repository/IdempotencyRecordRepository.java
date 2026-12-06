package br.com.auditpay.repository;

import br.com.auditpay.domain.model.IdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;

/** Registros de idempotência, indexados pela própria Idempotency-Key. */
public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, String> {
}