package br.com.auditpay.repository;

import br.com.auditpay.domain.model.RiskAssessmentAudit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** Trilha de auditoria das decisões (somente inserção). */
public interface RiskAssessmentAuditRepository extends JpaRepository<RiskAssessmentAudit, UUID> {

    List<RiskAssessmentAudit> findByTransactionIdOrderByCreatedAtAsc(UUID transactionId);
}