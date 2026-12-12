package com.scrooge.crm.meetingcopilot.domain.context;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.external.ExternalContextPort;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionInsightPolicy;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionQueryPort;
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
 *
 * <p>A source that cannot be read is reported as <em>unavailable</em>
 * ({@link ToolGatherResult#unavailable}), never as an empty result: "no records" and "could not look"
 * mean different things and the model is told which.
 */
@Service
public class ContextAssemblyService {

    private static final Logger log = LoggerFactory.getLogger(ContextAssemblyService.class);

    /** The CRM tool is always offered. */
    public static final String CRM_TOOL = "search_crm";
    /** Offered only while the transaction service is configured. */
    public static final String TRANSACTIONS_TOOL = "search_transactions";

    /** Short names for the Agent- and model-facing "unavailable" notes. */
    private static final Map<String, String> SOURCE_LABELS = Map.of(
            CRM_TOOL, "The CRM record",
            TRANSACTIONS_TOOL, "Bank transactions",
            "search_gmail", "Gmail",
            "search_calendar", "Google Calendar",
            "search_zoom", "Zoom");

    private final Clock clock;
    private final ContextBudget budget;
    private final ContextSelectionPolicy policy;
    private final SupersessionPolicy supersession = new SupersessionPolicy();
    private final TransactionInsightPolicy transactionInsights = new TransactionInsightPolicy();
    private final ClientDirectoryPort clientDirectory;
    private final TransactionQueryPort transactions;
    private final Map<String, List<ExternalContextPort>> externalPortsByToolName;
    private final MeetingContextSnapshotRepository snapshots;
    private final ContextItemRepository items;
    private final CopilotEventService auditEvents;

    /** What one gathering attempt yielded: candidates, or the reason the source could not be read. */
    private record Gathered(List<ContextCandidate> candidates, String unavailableNote) {
    }

    /**
     * @param externalContextPorts every approved external source, grouped by
     *                             {@link ExternalContextPort#toolName()}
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
     * The tools the model may call right now: the CRM always, plus each
     * source that is configured. A source that is not configured is
     * left out entirely, so the model is never invited to call a tool that
     * can only return nothing.
     */
    public List<String> availableTools(UUID agentId) {
        List<String> tools = new ArrayList<>();
        tools.add(CRM_TOOL);
        if (transactions.isAvailable()) {
            tools.add(TRANSACTIONS_TOOL);
        }
        externalPortsByToolName.entrySet().stream()
                .filter(entry -> entry.getValue().stream().anyMatch(port -> port.isAvailable(agentId)))
                .map(Map.Entry::getKey)
                .sorted()
                .forEach(tools::add);
        return List.copyOf(tools);
    }

    /**
     * Gathers from the one source {@code toolName} names, folds it into the
     * meeting's accumulated pool, and returns the items relevant to this
     * specific call (for the caller to record as citations). Invariant 5: a
     * failing source degrades to an "unavailable" result and a recorded event rather
     * than propagating.
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     */
    @Transactional
    public ToolGatherResult gatherForTool(ClientAccessGrant grant, Meeting meeting, String toolName) {
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(meeting, "meeting");
        if (!grant.clientId().equals(meeting.clientId())) {
            throw new IllegalArgumentException("grant is not for this meeting's client");
        }

        Gathered gathered = gatherByToolName(toolName, grant, meeting);
        if (gathered.unavailableNote() != null) {
            return ToolGatherResult.unavailable(gathered.unavailableNote());
        }
        List<ContextCandidate> newCandidates = gathered.candidates();

        MeetingContextSnapshot snapshot = snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(meeting.id())
                .orElseGet(() -> snapshots.save(MeetingContextSnapshot.build(
                        UUID.randomUUID(), meeting.id(), clock.instant(), 0, 0, clock.instant())));
        List<ContextItem> existing = items.findBySnapshotIdOrderByOrdinalAsc(snapshot.id());

        // Superseded rows stay in the table (an earlier answer can still preview what it cited) but are not part of
        // the pool: they would otherwise count against max-items / max-characters beside their own replacement.
        List<ContextCandidate> combined = supersession.pool(existing, newCandidates);

        ContextSelectionPolicy.Selection selection = policy.selectWithOmissions(combined, referenceTime(meeting), budget);
        List<SelectedContextItem> reselected = selection.selected();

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
        List<ContextItem> returned = newHashes.stream().map(byHash::get).filter(Objects::nonNull).toList();
        // Only records this call fetched count: an older item cut by a later re-selection is not "missing" from
        // what the model is about to be told, and window/duplicate exclusions are not budget omissions.
        boolean cutForBudget = newHashes.stream().anyMatch(selection.omittedForBudget()::contains);
        return cutForBudget ? ToolGatherResult.foundTruncatedByBudget(returned) : ToolGatherResult.found(returned);
    }

    /**
     * The instant the relevance window is measured from: a scheduled meeting's start, but "now" for a prep
     * workspace. A workspace has no real start (its stored one is just when it was opened) and stays in use for
     * days, so anchoring on it would leave a meeting next week permanently outside the lookahead.
     */
    private Instant referenceTime(Meeting meeting) {
        return meeting.isPrepOnly() ? clock.instant() : meeting.scheduledStart();
    }

    private Gathered gatherByToolName(String toolName, ClientAccessGrant grant, Meeting meeting) {
        return switch (toolName) {
            case CRM_TOOL -> gatherSafely(toolName, grant, meeting.id(), () -> clientDirectory.gather(grant.clientId()));
            case TRANSACTIONS_TOOL -> gatherSafely(toolName, grant, meeting.id(), () -> {
                Instant since = referenceTime(meeting).minus(budget.lookback());
                return transactionInsights.candidates(transactions.summarize(grant.clientId(), since), since);
            });
            default -> gatherExternal(toolName, grant, meeting);
        };
    }

    private Gathered gatherExternal(String toolName, ClientAccessGrant grant, Meeting meeting) {
        List<ExternalContextPort> matching = externalPortsByToolName.getOrDefault(toolName, List.of()).stream()
                .filter(port -> port.isAvailable(grant.agentId()))
                .toList();
        if (matching.isEmpty()) {
            return new Gathered(List.of(), describe(toolName, new SourceUnavailableException(Reason.NOT_CONNECTED, null)));
        }

        // Invariant 3: the registered email is the only thing a shared-account connector may
        // filter on. Without one there is nothing safe to ask for, so the answer is empty.
        String clientEmail;
        try {
            clientEmail = clientDirectory.contact(grant.clientId()).map(ClientContact::email).orElse("");
        } catch (RuntimeException e) {
            return new Gathered(List.of(), failed(toolName, grant, meeting.id(), e));
        }
        if (clientEmail.isBlank()) {
            return new Gathered(List.of(), null);
        }

        List<ContextCandidate> merged = new ArrayList<>();
        String note = null;
        for (ExternalContextPort port : matching) {
            Gathered one = gatherSafely(toolName, grant, meeting.id(),
                    () -> port.gather(grant.agentId(), grant.clientId(), clientEmail, referenceTime(meeting)));
            merged.addAll(one.candidates());
            note = note == null ? one.unavailableNote() : note;
        }
        // Partial success still counts: only report "unavailable" when nothing at all could be read.
        return new Gathered(merged, merged.isEmpty() ? note : null);
    }

    /**
     * Runs one gathering call, recording {@code CONNECTOR_FAILED} and reporting the source as
     * unavailable instead of propagating - see invariant 5. Access control is never in this path; a
     * failed access check fails closed, not gracefully.
     */
    private Gathered gatherSafely(
            String toolName, ClientAccessGrant grant, UUID meetingId, Supplier<List<ContextCandidate>> gather) {
        try {
            return new Gathered(gather.get(), null);
        } catch (RuntimeException e) {
            return new Gathered(List.of(), failed(toolName, grant, meetingId, e));
        }
    }

    /** Records the failure without its message (which can carry a URL or an address) and words it for the model. */
    private String failed(String toolName, ClientAccessGrant grant, UUID meetingId, RuntimeException e) {
        String reason = e instanceof SourceUnavailableException unavailable ? unavailable.reason().name() : e.getClass().getSimpleName();
        boolean operationalFailure = !(e instanceof SourceUnavailableException unavailable && unavailable.reason() == Reason.NOT_CONNECTED);
        if (operationalFailure) {
            log.warn("source unavailable: {} ({})", toolName, reason);
            auditEvents.record(grant.agentId(), meetingId, grant.clientId(), "CONNECTOR_FAILED",
                    CopilotEventOutcome.FAILED, toolName + ": " + reason);
        }
        return describe(toolName, e);
    }

    private static String describe(String toolName, RuntimeException e) {
        String label = SOURCE_LABELS.getOrDefault(toolName, toolName);
        return e instanceof SourceUnavailableException unavailable
                ? unavailable.describe(label)
                : label + " could not be read right now";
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
