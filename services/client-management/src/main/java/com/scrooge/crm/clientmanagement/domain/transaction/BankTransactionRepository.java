package com.scrooge.crm.clientmanagement.domain.transaction;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Client Management-owned transaction repository. Read queries return public-safe transaction rows
 * for an assigned Agent's client or account; they never join import checkpoints, rejections, raw
 * source payloads, or importer metadata.
 *
 * <p>
 * History reads are expressed as {@link TransactionHistorySpecification} predicates so optional
 * filters are applied only when present and the deployment legal entity is always enforced.
 * Ordering is supplied by the caller's {@code Pageable} as {@code occurredAt} with a deterministic
 * secondary {@code transactionId} tiebreaker, so equal occurrence instants never produce an unstable
 * page boundary.
 */
public interface BankTransactionRepository
    extends JpaRepository<BankTransaction, UUID>, JpaSpecificationExecutor<BankTransaction> {

    Optional<BankTransaction> findBySourceSystemAndBankTransactionId(String sourceSystem, String bankTransactionId);

    boolean existsByAccountId(UUID accountId);

    long countByAccountId(UUID accountId);

    long countByClientId(UUID clientId);

    /** Transaction detail, scoped to the deployment's legal entity. */
    Optional<BankTransaction> findByTransactionIdAndLegalEntityId(UUID transactionId, String legalEntityId);
}
