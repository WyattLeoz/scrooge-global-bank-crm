package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import java.util.List;

/**
 * What one invocation of the transaction import did: nothing, because another run held the import
 * lock; or the runs it completed, which for bank files is one per file and may be none.
 */
public record ImportInvocation(boolean lockHeldElsewhere, List<ImportRunSummary> runs) {

    public ImportInvocation {
        runs = List.copyOf(runs);
    }

    public static ImportInvocation lockHeld() {
        return new ImportInvocation(true, List.of());
    }

    public static ImportInvocation of(List<ImportRunSummary> runs) {
        return new ImportInvocation(false, runs);
    }

    /**
     * The scheduled task's exit status: 1 when any run failed, so ECS shows the task as failed. A run
     * with rejected records, a skipped duplicate file, an empty inbox, or an invocation skipped for
     * the lock exits 0.
     */
    public int exitStatus() {
        return runs.stream().anyMatch(run -> run.status() == ImportRunStatus.FAILED) ? 1 : 0;
    }
}
