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
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates invariant 4: gathers CRM, transaction and external context,
 * runs {@link ContextSelectionPolicy}, and persists the result as one
 * {@link MeetingContextSnapshot}.
 *
 * <p>Requires a {@link ClientAccessGrant} as a parameter rather than
 * performing the authorization check itself - the grant's Javadoc explains
 * why: fabricating one to call this method is a visible, deliberate act in
 * review, not a check a future caller could silently skip.
 */
@Service
public class ContextAssemblyService {

    private static final Logger log = LoggerFactory.getLogger(ContextAssemblyService.class);

    private final Clock clock;
    private final ContextBudget budget;
    private final ContextSelectionPolicy policy;
    private final ClientDirectoryPort clientDirectory;
    private final TransactionQueryPort transactions;
    private final List<ExternalContextPort> externalContextPorts;
    private final MeetingContextSnapshotRepository snapshots;
    private final ContextItemRepository items;
    private final CopilotEventService auditEvents;

    /**
     * @param externalContextPorts every approved external source (Phase 9: Google Calendar
     *                             live plus the Gmail stub) - Spring collects every
     *                             {@link ExternalContextPort} bean into this list automatically,
     *                             so adding a source is a new adapter, not a wiring change here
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
        this.externalContextPorts = List.copyOf(Objects.requireNonNull(externalContextPorts, "externalContextPorts"));
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.items = Objects.requireNonNull(items, "items");
        this.auditEvents = Objects.requireNonNull(auditEvents, "auditEvents");
    }

    /**
     * Builds and persists a context snapshot for {@code meeting}: gathers
     * every source, runs the selection policy, and writes the snapshot and
     * its items in one transaction.
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     */
    @Transactional
    public MeetingContextSnapshot assemble(ClientAccessGrant grant, Meeting meeting) {
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(meeting, "meeting");
        if (!grant.clientId().equals(meeting.clientId())) {
            throw new IllegalArgumentException("grant is not for this meeting's client");
        }

        Instant referenceTime = meeting.scheduledStart();

        // Invariant 5: a failed connector must not fail the whole snapshot - the agent
        // still gets what the surviving sources found, and the failure is recorded.
        List<ContextCandidate> candidates = new ArrayList<>();
        candidates.addAll(gatherSafely("crm", grant, meeting.id(), () -> clientDirectory.gather(grant.clientId())));
        candidates.addAll(gatherSafely("transactions", grant, meeting.id(), () -> transactions
                .summarize(grant.clientId(), referenceTime.minus(budget.lookback())).stream()
                .map(TransactionSummary::toCandidate)
                .toList()));
        for (ExternalContextPort port : externalContextPorts) {
            candidates.addAll(gatherSafely(port.getClass().getSimpleName(), grant, meeting.id(),
                    () -> port.gather(grant.clientId(), meeting.scheduledStart())));
        }

        List<SelectedContextItem> selected = policy.select(candidates, referenceTime, budget);

        Instant now = clock.instant();
        int totalCharacters = selected.stream().mapToInt(item -> item.content().length()).sum();

        MeetingContextSnapshot snapshot = snapshots.save(MeetingContextSnapshot.build(
                UUID.randomUUID(), meeting.id(), now, selected.size(), totalCharacters, now));

        List<ContextItem> rows = selected.stream()
                .map(item -> ContextItem.select(
                        UUID.randomUUID(), snapshot.id(), item.sourceKind(), item.sourceRef(),
                        item.occurredAt(), item.content(), item.contentHash(), item.ordinal()))
                .toList();
        items.saveAll(rows);

        auditEvents.record(grant.agentId(), meeting.id(), grant.clientId(), "SNAPSHOT_BUILT", CopilotEventOutcome.SUCCEEDED, null);

        return snapshot;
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

    /** The most recently built snapshot for a meeting - backs the API's "latest snapshot" reads. */
    public MeetingContextSnapshot requireLatestSnapshot(UUID meetingId) {
        return snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(meetingId)
                .orElseThrow(() -> new SnapshotNotFoundException(meetingId));
    }

    /** The items selected into one snapshot, in selection order. */
    public List<ContextItem> itemsOf(UUID snapshotId) {
        return items.findBySnapshotIdOrderByOrdinalAsc(snapshotId);
    }
}
