package com.scrooge.crm.meetingcopilot.domain.context;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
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

    private final Clock clock;
    private final ContextBudget budget;
    private final ContextSelectionPolicy policy;
    private final ClientDirectoryPort clientDirectory;
    private final TransactionQueryPort transactions;
    private final ExternalContextPort externalContext;
    private final MeetingContextSnapshotRepository snapshots;
    private final ContextItemRepository items;

    public ContextAssemblyService(
            Clock clock, ContextBudget budget, ClientDirectoryPort clientDirectory,
            TransactionQueryPort transactions, ExternalContextPort externalContext,
            MeetingContextSnapshotRepository snapshots, ContextItemRepository items) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.policy = new ContextSelectionPolicy();
        this.clientDirectory = Objects.requireNonNull(clientDirectory, "clientDirectory");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.externalContext = Objects.requireNonNull(externalContext, "externalContext");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.items = Objects.requireNonNull(items, "items");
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

        List<ContextCandidate> candidates = new ArrayList<>();
        candidates.addAll(clientDirectory.gather(grant.clientId()));
        candidates.addAll(transactions.summarize(grant.clientId(), referenceTime.minus(budget.lookback())).stream()
                .map(TransactionSummary::toCandidate)
                .toList());
        candidates.addAll(externalContext.gather(grant.clientId(), meeting.scheduledStart()));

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

        return snapshot;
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
