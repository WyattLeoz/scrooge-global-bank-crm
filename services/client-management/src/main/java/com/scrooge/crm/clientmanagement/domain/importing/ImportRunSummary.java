package com.scrooge.crm.clientmanagement.domain.importing;

import java.util.UUID;

/**
 * Outcome of one import execution: the terminal status, accumulated counts, and the last committed
 * opaque cursor. A partially successful or failed run leaves the committed cursor at the last page
 * that fully committed, so the next run resumes without repeating an unbounded history.
 */
public record ImportRunSummary(
    UUID runId,
    ImportRunStatus status,
    int processed,
    int accepted,
    int rejected,
    String committedCursor
) {
}
