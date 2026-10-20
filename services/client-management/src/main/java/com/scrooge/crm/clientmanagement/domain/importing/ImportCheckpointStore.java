package com.scrooge.crm.clientmanagement.domain.importing;

import java.time.Clock;
import org.springframework.stereotype.Service;

/**
 * Provides the single per-source checkpoint for an import run. The read is row-locked so two runs
 * that target the same source cannot advance the committed cursor concurrently. The checkpoint row
 * is created on first use.
 */
@Service
public class ImportCheckpointStore {

    private final ImportCheckpointRepository checkpoints;
    private final Clock clock;

    public ImportCheckpointStore(ImportCheckpointRepository checkpoints, Clock clock) {
        this.checkpoints = checkpoints;
        this.clock = clock;
    }

    /**
     * Returns the row-locked checkpoint for {@code (sourceSystem, legalEntityId)}, creating it when
     * absent. Must be called inside the page transaction so the lock is held until commit.
     */
    public ImportCheckpoint acquire(String sourceSystem, String legalEntityId) {
        return checkpoints.findWithLockBySourceSystemAndLegalEntityId(sourceSystem, legalEntityId)
            .orElseGet(() -> checkpoints.save(
                new ImportCheckpoint(sourceSystem, legalEntityId, clock.instant())));
    }
}
