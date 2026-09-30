package com.scrooge.crm.meetingcopilot.domain.context;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionQueryPort;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates invariant 4 for agentic retrieval: gathers from exactly one
 * named source at a time (as the chat loop's tool calls request), re-runs
 * {@link ContextSelectionPolicy} over the meeting's whole accumulated pool
 * so far (not just what this call fetched, so the budget still bounds the
 * conversation as a whole), and persists the result into the meeting's one
 * running {@link MeetingContextSnapshot}.
 *
 * <p>Replaces the earlier "gather every source once, up front" design - the
 * policy itself is unchanged, it is simply invoked once per tool call
 * instead of once per meeting.
 */
@Service
public class ContextAssemblyService {

    private static final Logger log = LoggerFactory.getLogger(ContextAssemblyService.class);

    private final Clock clock;
    private final ContextBudget budget;
    private final ContextSelectionPolicy policy;
    private final ClientDirectoryPort clientDirectory;
    private final TransactionQueryPort transactions;
    private final Map<String, List<ExternalContextPort>> externalPortsByToolName;
    private final MeetingContextSnapshotRepository snapshots;
    private final ContextItemRepository items;
    private final CopilotEventService auditEvents;

    /**
     * @param externalContextPorts every approved external source; grouped by
     *                             {@link ExternalContextPort#toolName()} so a
     *                             live adapter and its stub (e.g. Gmail)
     *                             answer the same tool call without either
     *                             needing to know about the other
     */
    public ContextAssemblyService(
            Clock clock, ContextBudget budget, ClientDirectoryPort clientDirectory,
            TransactionQueryPort transactions, List<ExternalContextPort> externalContextPorts,
            MeetingContextSnapshotRepository snapshots, ContextItemRepository items, CopilotEventService auditEvents) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.policy = new ContextSelectionPolicy();
        this.clientDirectory = Objects.requireNonNull(clientDirectory, "clientDirectory");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.externalPortsByToolName = Objects.requireNonNull(externalContextPorts, "externalContextPorts").stream()
                .collect(Collectors.groupingBy(ExternalContextPort::toolName));
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.items = Objects.requireNonNull(items, "items");
        this.auditEvents = Objects.requireNonNull(auditEvents, "auditEvents");
    }

    /**
     * Gathers from the one source {@code toolName} names, folds it into the
     * meeting's accumulated pool, and returns the items relevant to this
     * specific call (for the caller to record as citations). Invariant 5: a
     * failing source degrades to an empty result and a recorded event rather
     * than propagating.
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     */
    @Transactional
    public List<ContextItem> gatherForTool(ClientAccessGrant grant, Meeting meeting, String toolName) {
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(meeting, "meeting");
        if (!grant.clientId().equals(meeting.clientId())) {
            throw new IllegalArgumentException("grant is not for this meeting's client");
        }

        List<ContextCandidate> newCandidates = gatherByToolName(toolName, grant, meeting);

        MeetingContextSnapshot snapshot = snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(meeting.id())
                .orElseGet(() -> snapshots.save(MeetingContextSnapshot.build(
                        UUID.randomUUID(), meeting.id(), clock.instant(), 0, 0, clock.instant())));
        List<ContextItem> existing = items.findBySnapshotIdOrderByOrdinalAsc(snapshot.id());

        List<ContextCandidate> combined = new ArrayList<>(existing.size() + newCandidates.size());
        existing.forEach(item -> combined.add(item.toCandidate()));
        combined.addAll(newCandidates);

        List<SelectedContextItem> reselected = policy.select(combined, meeting.scheduledStart(), budget);

        Set<String> existingHashes = existing.stream().map(ContextItem::contentHash).collect(Collectors.toSet());
        Instant now = clock.instant();
        Map<String, ContextItem> byHash = new HashMap<>();
        existing.forEach(item -> byHash.put(item.contentHash(), item));

        int nextOrdinal = existing.size();
        for (SelectedContextItem selected : reselected) {
            if (existingHashes.contains(selected.contentHash())) {
                continue;
            }
            ContextItem row = items.save(ContextItem.select(
                    UUID.randomUUID(), snapshot.id(), selected.sourceKind(), selected.sourceRef(), selected.occurredAt(),
                    selected.content(), selected.title(), selected.sourceUrl(), selected.contentHash(), nextOrdinal++));
            byHash.put(row.contentHash(), row);
        }

        int totalCharacters = reselected.stream().mapToInt(selected -> selected.content().length()).sum();
        snapshot.recordAppend(now, reselected.size(), totalCharacters);
        snapshots.save(snapshot);

        Set<String> newHashes = newCandidates.stream()
                .map(candidate -> ContextSelectionPolicy.contentHash(candidate.content()))
                .collect(Collectors.toSet());
        return newHashes.stream().map(byHash::get).filter(Objects::nonNull).toList();
    }

    private List<ContextCandidate> gatherByToolName(String toolName, ClientAccessGrant grant, Meeting meeting) {
        return switch (toolName) {
            case "search_crm" -> gatherSafely("crm", grant, meeting.id(), () -> clientDirectory.gather(grant.clientId()));
            case "search_transactions" -> gatherSafely("transactions", grant, meeting.id(), () -> transactions
                    .summarize(grant.clientId(), meeting.scheduledStart().minus(budget.lookback())).stream()
                    .map(TransactionSummary::toCandidate)
                    .toList());
            default -> gatherExternal(toolName, grant, meeting);
        };
    }

    private List<ContextCandidate> gatherExternal(String toolName, ClientAccessGrant grant, Meeting meeting) {
        List<ExternalContextPort> matching = externalPortsByToolName.getOrDefault(toolName, List.of());
        List<ContextCandidate> merged = new ArrayList<>();
        for (ExternalContextPort port : matching) {
            merged.addAll(gatherSafely(port.getClass().getSimpleName(), grant, meeting.id(),
                    () -> port.gather(grant.clientId(), meeting.scheduledStart())));
        }
        return merged;
    }

    /**
     * Runs one gathering call, recording {@code CONNECTOR_FAILED} and returning
     * an empty list instead of propagating - see invariant 5. Access control is
     * never in this path; a failed access check fails closed, not gracefully.
     */
    private List<ContextCandidate> gatherSafely(
            String sourceName, ClientAccessGrant grant, UUID meetingId, Supplier<List<ContextCandidate>> gather) {
        try {
            return gather.get();
        } catch (RuntimeException e) {
            log.warn("connector failed: {}", sourceName, e);
            auditEvents.record(grant.agentId(), meetingId, grant.clientId(), "CONNECTOR_FAILED",
                    CopilotEventOutcome.FAILED, sourceName + ": " + e.getMessage());
            return List.of();
        }
    }

    /** Everything gathered for this meeting so far, or empty if the conversation hasn't started. */
    public Optional<MeetingContextSnapshot> latestSnapshot(UUID meetingId) {
        return snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(meetingId);
    }

    /** The items in one snapshot, in selection order. */
    public List<ContextItem> itemsOf(UUID snapshotId) {
        return items.findBySnapshotIdOrderByOrdinalAsc(snapshotId);
    }
}
