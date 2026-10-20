package com.scrooge.crm.clientmanagement.domain.importing;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface ImportCheckpointRepository extends JpaRepository<ImportCheckpoint, UUID> {

    Optional<ImportCheckpoint> findBySourceSystemAndLegalEntityId(String sourceSystem, String legalEntityId);

    /**
     * Row-locked read of the source checkpoint. Two import runs that target the same source
     * serialize here, so only one run can advance the committed cursor at a time; the second run
     * blocks until the first commits or rolls back.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ImportCheckpoint> findWithLockBySourceSystemAndLegalEntityId(String sourceSystem, String legalEntityId);
}
