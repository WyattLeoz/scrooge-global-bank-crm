package com.scrooge.crm.meetingcopilot.infrastructure.bank;

import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionQueryPort;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Stub {@link TransactionQueryPort}. The Scrooge Global Bank read-only
 * transaction API is not part of this repository; this stands in until it
 * ships, swapped behind the unchanged port (Phase 0 decision 2's pattern).
 *
 * <p>{@link #seed} lets a test or the Phase 10 demo populate a client's
 * summarised transactions.
 */
@Component
public class InMemoryTransactionQueryAdapter implements TransactionQueryPort {

    private final Map<UUID, List<TransactionSummary>> byClient = new ConcurrentHashMap<>();

    @Override
    public List<TransactionSummary> summarize(UUID clientId, Instant since) {
        return byClient.getOrDefault(clientId, List.of()).stream()
                .filter(summary -> !summary.occurredAt().isBefore(since))
                .toList();
    }

    public void seed(UUID clientId, List<TransactionSummary> summaries) {
        byClient.put(clientId, List.copyOf(summaries));
    }
}
