package com.scrooge.crm.meetingcopilot.domain.transaction;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Read-only access to Scrooge Global Bank transaction data (Phase 0 decision
 * 5: summarisation lives in this service, not the bank's).
 */
public interface TransactionQueryPort {

    List<TransactionSummary> summarize(UUID clientId, Instant since);
}
