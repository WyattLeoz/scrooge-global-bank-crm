package com.scrooge.crm.clientmanagement.domain.client;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;

public interface ClientRepository extends JpaRepository<Client, UUID>, JpaSpecificationExecutor<Client> {

    Optional<Client> findByLegalEntityIdAndClientIdAndLifecycleNot(
        String legalEntityId,
        UUID clientId,
        ClientLifecycle lifecycle
    );

    Optional<Client> findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
        String legalEntityId,
        String owningAgentId,
        UUID clientId,
        ClientLifecycle lifecycle
    );

    Optional<Client> findByClientId(UUID clientId);

    /**
     * Row-locked reads that serialize Account-creation reservations against client deletion
     * (CPM08/CPM21/CPM25). Both paths lock the client row before their guards, so whichever runs
     * second sees the other's committed outcome instead of racing past its check.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Client> findWithLockByClientId(UUID clientId);

    /** Any lifecycle, soft-deleted included: erasure applies to deleted clients too. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Client> findWithLockByLegalEntityIdAndClientId(String legalEntityId, UUID clientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Client> findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
        String legalEntityId,
        String owningAgentId,
        UUID clientId,
        ClientLifecycle lifecycle
    );

    /**
     * Row-locked bulk read for the promotion ownership transfer: every non-deleted client of one
     * Agent is held for update, so the move is all-or-nothing against a concurrent creation.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Client> findAllByLegalEntityIdAndOwningAgentIdAndLifecycleNot(
        String legalEntityId,
        String owningAgentId,
        ClientLifecycle lifecycle
    );

    boolean existsByLegalEntityIdAndEmailNormalized(String legalEntityId, String emailNormalized);

    boolean existsByLegalEntityIdAndPhoneCanonical(String legalEntityId, String phoneCanonical);

    /** Includes soft-deleted clients, like email and phone: a deleted client's NRIC/FIN is not reused. */
    boolean existsByLegalEntityIdAndNricHmac(String legalEntityId, String nricHmac);
}

