package com.scrooge.crm.clientmanagement.domain.importing;

import java.util.UUID;

/** Outcome of one import run: its terminal status and counts. */
public record ImportRunSummary(
    UUID runId,
    ImportRunStatus status,
    int processed,
    int accepted,
    int rejected
) {
}
