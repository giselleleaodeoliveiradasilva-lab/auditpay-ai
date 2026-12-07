package br.com.auditpay.repository;

import br.com.auditpay.domain.model.PayerActivity;
import br.com.auditpay.domain.model.Transaction;
import br.com.auditpay.domain.model.TransactionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.UUID;

/** Acesso a dados de transações. A implementação é gerada pelo Spring Data JPA. */
public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    /** Transações em um status, paginadas. Usa o índice {@code (status, created_at)}. */
    Page<Transaction> findByStatus(TransactionStatus status, Pageable pageable);

    /**
     * Atividade do pagador desde {@code since}, ignorando transações rejeitadas (que não movimentaram valor).
     * Usa o índice {@code (payer_id, created_at)}. Sempre devolve uma linha (zeros se não houver histórico).
     */
    @Query("""
            select new br.com.auditpay.domain.model.PayerActivity(count(t), sum(t.amount))
            from Transaction t
            where t.payerId = :payerId
              and t.createdAt >= :since
              and t.status <> br.com.auditpay.domain.model.TransactionStatus.REJECTED
            """)
    PayerActivity summarizeActivity(@Param("payerId") UUID payerId, @Param("since") LocalDateTime since);
}