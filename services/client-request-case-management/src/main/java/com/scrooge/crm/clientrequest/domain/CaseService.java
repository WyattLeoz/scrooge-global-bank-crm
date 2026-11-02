package com.scrooge.crm.clientrequest.domain;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.scrooge.crm.clientrequest.domain.priority.CaseFacts;
import com.scrooge.crm.clientrequest.domain.priority.PriorityMatch;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRule;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRules;
import com.scrooge.crm.clientrequest.domain.priority.PriorityService;
import java.util.Comparator;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CaseService {

    /** Actor recorded for changes no person made: intake, classification, a client's reply. */
    public static final String SYSTEM_ACTOR = "system";

    /*
     * Audit actions for the kinds of edit that used to share CASE_EDITED. Editing the client or the details is still
     * CASE_EDITED, and records already written as CASE_EDITED stay as they are.
     */
    public static final String DUE_DATE_CHANGED = "CASE_DUE_DATE_CHANGED";
    public static final String CATEGORY_CHANGED = "CASE_CATEGORY_CHANGED";
    public static final String CATEGORY_CONFIRMED = "CASE_CATEGORY_CONFIRMED";
    public static final String MERGED = "CASE_MERGED";
    public static final String MARKED_NOT_REPEAT = "CASE_MARKED_NOT_REPEAT";
    public static final String HANDED_OVER = "CASE_HANDED_OVER";
    public static final String CHECK_IN_HANDED_OVER = "CASE_CHECK_IN_HANDED_OVER";

    private static final Set<CaseStatus> CLOSED = EnumSet.of(CaseStatus.REJECTED, CaseStatus.COMPLETED);
    private static final int MAX_NOTE = 1000;

    private com.scrooge.crm.clientrequest.domain.StaffReadScope staffReads = com.scrooge.crm.clientrequest.domain.StaffReadScope.NONE;

    @org.springframework.beans.factory.annotation.Autowired
    public void configureStaffReads(com.scrooge.crm.clientrequest.domain.StaffReadScope scope) { this.staffReads = scope; }

    private final RequestCaseRepository cases;
    private final CaseFlagRepository flags;
    private final CaseEventRepository events;
    private final AuditOutboxRepository auditOutbox;
    private final CaseRequirementRepository requirements;
    private final CaseMessageRepository messages;
    private final CaseAttachmentRepository attachments;
    private final ReplyDraftUseRepository draftUses;
    private final com.scrooge.crm.clientrequest.domain.documents.AttachmentReadingRepository readings;
    private final com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository meetingNotes;
    private final RepeatDismissalRepository dismissals;
    private final CaseTransitionPolicy policy;
    private final AgentClientAccessPort clientAccess;
    private final PriorityService priorities;
    private final Clock clock;

    public CaseService(
        RequestCaseRepository cases,
        CaseFlagRepository flags,
        CaseEventRepository events,
        AuditOutboxRepository auditOutbox,
        CaseRequirementRepository requirements,
        CaseMessageRepository messages,
        CaseAttachmentRepository attachments,
        ReplyDraftUseRepository draftUses,
        com.scrooge.crm.clientrequest.domain.documents.AttachmentReadingRepository readings,
        com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository meetingNotes,
        RepeatDismissalRepository dismissals,
        AgentClientAccessPort clientAccess,
        PriorityService priorities,
        Clock clock
    ) {
        this.cases = cases;
        this.flags = flags;
        this.events = events;
        this.auditOutbox = auditOutbox;
        this.requirements = requirements;
        this.messages = messages;
        this.attachments = attachments;
        this.draftUses = draftUses;
        this.readings = readings;
        this.meetingNotes = meetingNotes;
        this.dismissals = dismissals;
        this.policy = new CaseTransitionPolicy();
        this.clientAccess = clientAccess;
        this.priorities = priorities;
        this.clock = clock;
    }

    @Transactional
    public CaseDetail create(CreateCaseCommand command, String agentId) {
        requireClientAccess(agentId, command.clientRef());
        Instant now = clock.instant();
        RequestCase created = cases.save(RequestCase.open(
            nextCaseNumber(now), command.category(), command.clientName(), command.clientRef(), command.details(), callerUserId(agentId), now));
        CaseEvent opened = new CaseEvent(created.id(), CaseEventType.CREATED, agentId, null, CaseStatus.NEW, proposedNote(command), now);
        // The agent opened it; the audit record also says AI proposed it.
        record(created, opened, "CASE_CREATED", command.proposedFrom() == null ? null : AuditTrail.AI_PROPOSED);
        addRequirements(created);
        return detail(created, agentId);
    }

    /** Says on the timeline that AI proposed the case and the agent opened it. */
    private static String proposedNote(CreateCaseCommand command) {
        if (command.proposedFrom() == null) {
            return null;
        }
        return switch (command.proposedFrom()) {
            case DEBRIEF -> "Proposed by AI from the agent's notes after talking to the client; opened by the agent";
            case TRANSCRIPT -> "Proposed by AI from a meeting transcript with the client; opened by the agent";
        };
    }

    /** Opens a case from a client's email. Returns the new case number. */
    @Transactional
    public String openFromEmail(MailMessage mail, ClientContact client, Classification classification, String agentId) {
        return openFromEmail(mail, client, classification, agentId, callerUserId(agentId));
    }

    /**
     * Opens a case from a client's email for {@code assignee}, the agent's User Management id. Background intake has no
     * request to read the id from, so it passes the one Fetch recorded.
     */
    @Transactional
    public String openFromEmail(MailMessage mail, ClientContact client, Classification classification, String agentId, UUID assignee) {
        requireClientAccess(agentId, client.clientId());
        Instant now = clock.instant();
        RequestCase created = cases.save(RequestCase.fromEmail(
            nextCaseNumber(now), client.name(), client.clientId(), mail.fromAddress(), truncate(mail.subject(), 500),
            caseDetails(mail), mail.id(), mail.threadId(), mail.receivedAt(), classification, assignee, now));
        record(created, new CaseEvent(created.id(), CaseEventType.CREATED, SYSTEM_ACTOR, null, CaseStatus.NEW,
            "Opened from an email the client sent to " + Optional.ofNullable(mail.toAddress()).orElse("the agent's mailbox"), now));
        record(created, new CaseEvent(created.id(), CaseEventType.CLASSIFIED, SYSTEM_ACTOR, null, null, classificationNote(classification), now));
        recordInbound(created, mail);
        addRequirements(created);
        return created.caseNumber();
    }

    /**
     * The open case a new email in {@code threadId} belongs to, if there is one. A case merged as a repeat is closed, and later
     * mail in its thread goes to the case it was merged into while that one is open.
     */
    @Transactional(readOnly = true)
    public Optional<RequestCase> openCaseInThread(String agentId, String threadId) {
        return openCaseInThread(callerUserId(agentId), threadId);
    }

    /** As above, for the agent with User Management id {@code userId}. */
    @Transactional(readOnly = true)
    public Optional<RequestCase> openCaseInThread(UUID userId, String threadId) {
        if (threadId == null) {
            return Optional.empty();
        }
        Optional<RequestCase> open = cases.findFirstByAssignedUserIdAndSourceThreadIdAndStatusNotInOrderByCreatedAtDesc(userId, threadId, CLOSED);
        if (open.isPresent()) {
            return open;
        }
        Optional<RequestCase> merged = cases.findFirstByAssignedUserIdAndSourceThreadIdAndMergedIntoIdNotNullOrderByCreatedAtDesc(userId, threadId);
        // A case merged into one that was itself merged later: follow the chain, a few steps at most.
        for (int step = 0; step < 5 && merged.isPresent() && merged.get().mergedIntoId() != null; step++) {
            merged = cases.findById(merged.get().mergedIntoId());
        }
        return merged.filter(c -> !c.status().isTerminal() && c.assignedTo(userId));
    }

    /**
     * Adds a later client email to its case. A case waiting on the client goes back to review, since the
     * reply is what it was waiting for.
     */
    @Transactional
    public void recordClientReply(UUID caseId, MailMessage mail) {
        RequestCase requestCase = cases.findById(caseId).orElseThrow();
        Instant now = clock.instant();
        recordInbound(requestCase, mail);
        int attached = mail.attachments().size();
        record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.CLIENT_REPLIED, SYSTEM_ACTOR, null, null,
            attached == 0 ? "The client replied" : "The client replied with " + attached + (attached == 1 ? " attachment" : " attachments"), now));
        if (requestCase.status() == CaseStatus.NEEDS_INFORMATION) {
            requestCase.moveTo(CaseStatus.IN_REVIEW, now);
            record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.STATUS_CHANGED, SYSTEM_ACTOR,
                CaseStatus.NEEDS_INFORMATION, CaseStatus.IN_REVIEW, "The client replied", now));
        } else {
            requestCase.touch(now);
        }
    }

    /** The attachments that came with one email, for reading after intake. */
    @Transactional(readOnly = true)
    public List<CaseAttachment> attachmentsOf(String gmailMessageId) {
        return attachments.findByGmailMessageId(gmailMessageId);
    }

    public boolean isImported(String gmailMessageId) {
        return messages.existsByGmailMessageId(gmailMessageId);
    }

    @Transactional(readOnly = true)
    public Page<CaseView> list(String agentId, CaseStatus status, RequestCategory category, boolean flaggedOnly, int page, int size) {
        return list(agentId, status, category, flaggedOnly, null, false, page, size);
    }

    /**
     * @param priority      only cases whose priority is this rule number; 0 for open cases no rule matches. Agents only.
     * @param byPriority    most urgent first (rule 1, then 2, ..., then no rule, then closed), newest first within each.
     *                      Agents only: an administrator has no rules, so their list is newest first.
     */
    @Transactional(readOnly = true)
    public Page<CaseView> list(String agentId, CaseStatus status, RequestCategory category, boolean flaggedOnly, Integer priority,
                               boolean byPriority, int page, int size) {
        return list(agentId, status, category, flaggedOnly, priority, byPriority, false, page, size);
    }

    /** @param dueSoon only open cases due within a day ({@link CaseDeadlines#DUE_SOON}) or already overdue */
    @Transactional(readOnly = true)
    public Page<CaseView> list(String agentId, CaseStatus status, RequestCategory category, boolean flaggedOnly, Integer priority,
                               boolean byPriority, boolean dueSoon, int page, int size) {
        Sort newest = Sort.by(Sort.Direction.DESC, "updatedAt");
        Instant dueBy = dueSoon ? clock.instant().plus(CaseDeadlines.DUE_SOON) : null;
        if (staffReads.isAdministrator()) {
            Page<RequestCase> found = cases.findAll(CaseSearchSpecification.forClients(staffReads.clientIds(), status, category, dueBy),
                PageRequest.of(page, size, newest));
            return withViews(found, agentId, Map.of());
        }
        var spec = CaseSearchSpecification.forAgent(callerUserId(agentId), agentId, status, category, flaggedOnly, dueBy);
        List<PriorityRule> rules = priorities.rulesFor(agentId).rules();
        if (priority == null && !byPriority) {
            Page<RequestCase> found = cases.findAll(spec, PageRequest.of(page, size, newest));
            return withViews(found, agentId, ranks(found.getContent(), agentId, rules));
        }
        // Priority depends on time and on each agent's own rules, so it is worked out here, over the agent's
        // matching cases, rather than stored and sorted in the database.
        List<RequestCase> all = cases.findAll(spec, newest);
        Map<UUID, PriorityMatch> ranked = ranks(all, agentId, rules);
        var matching = all.stream()
            .filter(c -> priority == null || (priority == 0
                ? !c.status().isTerminal() && !ranked.containsKey(c.id())
                : ranked.containsKey(c.id()) && ranked.get(c.id()).rank() == priority));
        // A stable sort: newest first still holds within each priority.
        List<RequestCase> chosen = (byPriority ? matching.sorted(Comparator.comparingInt(c -> sortKey(c, ranked))) : matching).toList();
        int from = Math.min(page * size, chosen.size());
        Page<RequestCase> found = new PageImpl<>(chosen.subList(from, Math.min(from + size, chosen.size())), PageRequest.of(page, size), chosen.size());
        return withViews(found, agentId, ranked);
    }

    private static int sortKey(RequestCase c, Map<UUID, PriorityMatch> ranked) {
        PriorityMatch match = ranked.get(c.id());
        return match != null ? match.rank() : c.status().isTerminal() ? Integer.MAX_VALUE : Integer.MAX_VALUE - 1;
    }

    /** Each open case's priority under the agent's rules, keyed by case id; cases no rule matches are absent. */
    private Map<UUID, PriorityMatch> ranks(List<RequestCase> found, String agentId, List<PriorityRule> rules) {
        List<UUID> open = found.stream().filter(c -> !c.status().isTerminal()).map(RequestCase::id).toList();
        if (open.isEmpty()) {
            return Map.of();
        }
        Map<UUID, CaseMessage> latest = messages.findLatestByCaseIdIn(open).stream()
            .collect(Collectors.toMap(CaseMessage::caseId, Function.identity(), (a, b) -> a));
        Set<UUID> flagged = flags.findByAgentIdAndCaseIdIn(agentId, open).stream().map(CaseFlag::caseId).collect(Collectors.toSet());
        Instant now = clock.instant();
        Map<UUID, PriorityMatch> ranked = new java.util.HashMap<>();
        for (RequestCase c : found) {
            PriorityRules.rank(rules, new CaseFacts(c, latest.get(c.id()), flagged.contains(c.id()), now))
                .ifPresent(match -> ranked.put(c.id(), match));
        }
        return ranked;
    }

    private Page<CaseView> withViews(Page<RequestCase> found, String agentId, Map<UUID, PriorityMatch> ranked) {
        Set<UUID> flagged = flags.findByAgentIdAndCaseIdIn(agentId, found.map(RequestCase::id).getContent()).stream()
            .map(CaseFlag::caseId)
            .collect(Collectors.toSet());
        Set<UUID> incomplete = found.getContent().stream()
            .filter(c -> requirements.existsByCaseIdAndStatus(c.id(), RequirementStatus.PENDING))
            .map(RequestCase::id)
            .collect(Collectors.toSet());
        return found.map(c -> view(c, flagged.contains(c.id()), incomplete.contains(c.id()), ranked.get(c.id())));
    }

    @Transactional(readOnly = true)
    public CaseDetail get(String caseNumber, String agentId) {
        return detail(load(caseNumber, agentId), agentId);
    }

    /** How long after a case is completed it is still brought up for a check-in with the client. */
    public static final java.time.Duration RECENTLY_COMPLETED = java.time.Duration.ofDays(30);

    /**
     * The agent's own cases that matter when getting back to a client: the open ones, soonest due first, so no one pitches
     * a product to a client waiting on a fix, and the ones completed in the last {@link #RECENTLY_COMPLETED}, for a check-in.
     * A check-in follows a client handed over after their case was completed; the new agent's is marked as handed over.
     * An administrator has no follow-ups and gets none.
     */
    @Transactional(readOnly = true)
    public ClientCases clientCases(String agentId) {
        if (staffReads.isAdministrator()) {
            return new ClientCases(List.of(), List.of());
        }
        UUID userId = callerUserId(agentId);
        Instant now = clock.instant();
        List<CaseView> open = cases.findByAssignedUserIdAndStatusNotInOrderByDueAtAsc(userId, CLOSED).stream()
            .map(c -> view(c, false, false, null))
            .toList();
        List<ClientCases.Completed> completed = cases.findCheckInsSince(userId, CaseStatus.COMPLETED, now.minus(RECENTLY_COMPLETED)).stream()
            .map(row -> new ClientCases.Completed((RequestCase) row[0], (Instant) row[1], !((RequestCase) row[0]).assignedTo(userId)))
            .toList();
        return new ClientCases(open, completed);
    }

    /** @param open each with its deadline state; flags, checklist and priority are not worked out here */
    public record ClientCases(List<CaseView> open, List<Completed> completed) {

        /** @param handedOver completed by the client's previous agent, before the client moved to this one */
        public record Completed(RequestCase requestCase, Instant completedAt, boolean handedOver) {
        }
    }

    /** How many closed cases {@link #similar} looks through. */
    private static final int SIMILAR_POOL = 200;

    /**
     * How the agent's own closed cases in this case's category ended, and the closest few. Only for the case's own agent: an
     * administrator reading it gets none.
     */
    @Transactional(readOnly = true)
    public SimilarCases similar(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (!requestCase.assignedTo(callerUserId(agentId))) {
            return SimilarCases.NONE;
        }
        List<SimilarCases.Closed> closed = cases.findClosedSince(requestCase.assignedUserId(), requestCase.category(), CLOSED,
                clock.instant().minus(SimilarCases.LOOK_BACK), PageRequest.of(0, SIMILAR_POOL)).stream()
            .map(row -> new SimilarCases.Closed((RequestCase) row[0], (Instant) row[1]))
            .toList();
        Map<UUID, List<CaseRequirement>> checklists = closed.isEmpty() ? Map.of()
            : requirements.findByCaseIdInOrderByPositionAsc(closed.stream().map(c -> c.requestCase().id()).toList()).stream()
                .collect(Collectors.groupingBy(CaseRequirement::caseId));
        return SimilarCases.of(requestCase, closed, checklists);
    }

    /** This client's other cases the caller may see, newest first: an agent's own, or all for an administrator. */
    @Transactional(readOnly = true)
    public List<RequestCase> otherCasesForClient(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        return staffReads.isAdministrator()
            ? cases.findTop10ByClientRefAndIdNotOrderByCreatedAtDesc(requestCase.clientRef(), requestCase.id())
            : cases.findTop10ByClientRefAndAssignedUserIdAndIdNotOrderByCreatedAtDesc(requestCase.clientRef(), callerUserId(agentId),
                requestCase.id());
    }

    @Transactional
    public CaseDetail edit(String caseNumber, String agentId, UpdateCaseCommand command) {
        RequestCase requestCase = loadOpen(caseNumber, agentId);
        if (command.clientRef() != null) {
            requireClientAccess(agentId, command.clientRef());
        }
        Instant now = clock.instant();
        RequestCategory before = requestCase.category();
        if (requestCase.changeCategory(command.category(), now)) {
            // A new category needs different documents; nothing already marked carries over.
            requirements.deleteByCaseId(requestCase.id());
            addRequirements(requestCase);
            record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.EDITED, agentId, null, null,
                "Category changed from " + label(before) + " to " + label(requestCase.category()), now), CATEGORY_CHANGED, null);
        }
        if (command.clientName() != null || command.clientRef() != null || command.details() != null) {
            requestCase.edit(command.clientName(), command.clientRef(), command.details(), now);
            record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.EDITED, agentId, null, null, "Case details updated", now));
        }
        Instant dueBefore = requestCase.dueAt();
        if (command.dueAt() != null) {
            if (!command.dueAt().isAfter(requestCase.createdAt())) {
                throw new CaseValidationException("dueAt", "The due date must be after the case opened");
            }
            if (requestCase.changeDueAt(command.dueAt(), now)) {
                record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.EDITED, agentId, null, null,
                    "Due date changed from " + day(dueBefore) + " to " + day(requestCase.dueAt()), now), DUE_DATE_CHANGED, null);
            }
        }
        return detail(requestCase, agentId);
    }

    @Transactional
    public CaseDetail confirmCategory(String caseNumber, String agentId) {
        RequestCase requestCase = loadOpen(caseNumber, agentId);
        if (requestCase.categoryNeedsReview()) {
            Instant now = clock.instant();
            requestCase.confirmCategory(now);
            record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.EDITED, agentId, null, null,
                "Category " + label(requestCase.category()) + " confirmed", now), CATEGORY_CONFIRMED, null);
        }
        return detail(requestCase, agentId);
    }

    @Transactional
    public CaseDetail changeStatus(String caseNumber, String agentId, CaseStatus target, String reason) {
        RequestCase requestCase = load(caseNumber, agentId);
        CaseStatus from = requestCase.status();
        if (!policy.permits(from, target)) {
            throw new IllegalCaseTransitionException(from, target);
        }
        String trimmedReason = reason == null || reason.isBlank() ? null : reason.trim();
        if (policy.requiresReason(target) && trimmedReason == null) {
            throw new CaseValidationException("reason", "A reason is required to move a case to " + target);
        }
        if (target == CaseStatus.APPROVED && requirements.existsByCaseIdAndStatus(requestCase.id(), RequirementStatus.PENDING)) {
            throw new CaseValidationException("requirements",
                "Every requirement must be received or marked not applicable before the case is approved");
        }
        Instant now = clock.instant();
        requestCase.moveTo(target, now);
        record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.STATUS_CHANGED, agentId, from, target, trimmedReason, now));
        return detail(requestCase, agentId);
    }

    /**
     * Merges a repeat into the earlier case it repeats, once the agent confirms. The repeat's emails, attachments and meeting
     * notes move to the earlier case, what the repeat already settled on its checklist settles the same pending items there,
     * and the repeat is rejected, pointing at the case that carries on. Both timelines say so. Returns the case that carries on.
     */
    @Transactional
    public CaseDetail merge(String caseNumber, String agentId, String intoCaseNumber) {
        RequestCase repeat = loadOpen(caseNumber, agentId);
        RequestCase original = loadOpen(intoCaseNumber, agentId);
        if (repeat.id().equals(original.id())) {
            throw new CaseValidationException("into", "A case cannot be merged into itself");
        }
        if (!repeat.clientRef().equals(original.clientRef())) {
            throw new CaseValidationException("into", "Only cases for the same client can be merged");
        }
        if (!policy.permits(repeat.status(), CaseStatus.REJECTED)) {
            throw new CaseValidationException("into", "An approved case cannot be merged; complete it instead");
        }
        Instant now = clock.instant();
        List<String> moved = new java.util.ArrayList<>();
        int emails = messages.moveToCase(repeat.id(), original.id());
        int files = attachments.moveToCase(repeat.id(), original.id());
        int notes = meetingNotes.moveToCase(repeat.id(), original.id());
        if (emails > 0) moved.add(count(emails, "email"));
        if (files > 0) moved.add(count(files, "attachment"));
        if (notes > 0) moved.add(count(notes, "meeting note"));
        int settled = settleFrom(repeat, original, agentId, now);
        CaseStatus from = repeat.status();
        repeat.mergeInto(original, now);
        record(repeat, new CaseEvent(repeat.id(), CaseEventType.STATUS_CHANGED, agentId, from, CaseStatus.REJECTED,
            "Merged into " + original.caseNumber() + " as a repeat", now));
        original.touch(now);
        record(original, new CaseEvent(original.id(), CaseEventType.EDITED, agentId, null, null,
            repeat.caseNumber() + " merged into this case as a repeat"
                + (moved.isEmpty() ? "" : "; moved " + String.join(", ", moved))
                + (settled == 0 ? "" : "; " + count(settled, "checklist item") + " settled from it"), now), MERGED, null);
        return detail(original, agentId);
    }

    /** Settles the original's pending checklist items with what the repeat already settled. Returns how many. */
    private int settleFrom(RequestCase repeat, RequestCase original, String agentId, Instant now) {
        Map<RequirementCode, CaseRequirement> settled = requirements.findByCaseIdOrderByPositionAsc(repeat.id()).stream()
            .filter(r -> r.status() != RequirementStatus.PENDING)
            .collect(Collectors.toMap(CaseRequirement::code, Function.identity()));
        int carried = 0;
        for (CaseRequirement pending : requirements.findByCaseIdOrderByPositionAsc(original.id())) {
            CaseRequirement done = settled.get(pending.code());
            if (pending.status() == RequirementStatus.PENDING && done != null) {
                pending.update(done.status(), done.attachmentId(),
                    truncate("From " + repeat.caseNumber() + (done.note() == null ? "" : ": " + done.note()), MAX_NOTE), agentId, now);
                carried++;
            }
        }
        return carried;
    }

    /** The agent says this case is not a repeat of the other, which is then not suggested again. */
    @Transactional
    public CaseDetail notARepeat(String caseNumber, String agentId, String otherCaseNumber) {
        RequestCase requestCase = loadOpen(caseNumber, agentId);
        RequestCase other = load(otherCaseNumber, agentId);
        if (!dismissals.existsByCaseIdAndOtherCaseId(requestCase.id(), other.id())) {
            Instant now = clock.instant();
            dismissals.save(new RepeatDismissal(requestCase.id(), other.id(), agentId, now));
            requestCase.touch(now);
            record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.EDITED, agentId, null, null,
                "Marked as not a repeat of " + other.caseNumber(), now), MARKED_NOT_REPEAT, null);
        }
        return detail(requestCase, agentId);
    }

    @Transactional
    public CaseDetail updateRequirement(
        String caseNumber, String agentId, RequirementCode code, RequirementStatus status, UUID attachmentId, String note
    ) {
        RequestCase requestCase = loadOpen(caseNumber, agentId);
        CaseRequirement requirement = requirements.findByCaseIdAndCode(requestCase.id(), code)
            .orElseThrow(() -> new CaseValidationException("code", "This case has no requirement " + code));
        if (attachmentId != null && status == RequirementStatus.RECEIVED
            && attachments.findByIdAndCaseId(attachmentId, requestCase.id()).isEmpty()) {
            throw new CaseValidationException("attachmentId", "That attachment is not on this case");
        }
        String trimmedNote = note == null || note.isBlank() ? null : truncate(note.trim(), MAX_NOTE);
        Instant now = clock.instant();
        requirement.update(status, attachmentId, trimmedNote, agentId, now);
        requestCase.touch(now);
        record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.REQUIREMENT_UPDATED, agentId, null, null,
            code.label() + ": " + statusLabel(status) + (trimmedNote == null ? "" : " (" + trimmedNote + ")"), now));
        return detail(requestCase, agentId);
    }

    /**
     * What a reply on this case needs: where to send it and what to thread it under. Read before the
     * mail is sent, so a case the agent may not reply on never reaches the mailbox.
     */
    @Transactional(readOnly = true)
    public ReplyTarget replyTarget(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (!requestCase.repliesByEmail()) {
            throw new CaseNotRepliableException(caseNumber);
        }
        CaseMessage last = messages.findFirstByCaseIdAndDirectionOrderByOccurredAtDesc(requestCase.id(), CaseMessage.Direction.INBOUND)
            .orElseThrow(() -> new CaseNotRepliableException(caseNumber));
        String subject = Optional.ofNullable(requestCase.subject()).filter(s -> !s.isBlank()).orElse("Your request " + caseNumber);
        if (!subject.toLowerCase(Locale.ROOT).startsWith("re:")) {
            subject = "Re: " + subject;
        }
        return new ReplyTarget(requestCase.clientEmail(), truncate(subject, 500), requestCase.sourceThreadId(), last.rfcMessageId());
    }

    /** Records one use of Draft reply, for measuring how often it is used and how much agents change it. */
    @Transactional
    public void recordDraft(String caseNumber, String agentId, String generatedBy, String model, String fallback, int warningCount,
                            String text) {
        RequestCase requestCase = load(caseNumber, agentId);
        draftUses.save(new ReplyDraftUse(requestCase.id(), agentId, generatedBy, model, fallback, warningCount, text, clock.instant()));
        // Which wrote it and, for the standard reply, why; never the draft itself.
        auditOutbox.save(AuditOutbox.action(AuditTrail.REPLY_DRAFTED, requestCase.id(), requestCase.clientRef(), agentId, clock.instant(),
            "model".equals(generatedBy) ? AuditTrail.AI_MODEL : AuditTrail.STANDARD_REPLY, AuditTrail.code(fallback)));
    }

    /** Records a reply that has already been sent, and how much it changed the agent's latest unsent draft, if any. */
    @Transactional
    public CaseDetail recordReply(String caseNumber, String agentId, ReplyTarget target, SentMail sent, String body) {
        RequestCase requestCase = load(caseNumber, agentId);
        Instant now = clock.instant();
        CaseMessage reply = messages.save(
            CaseMessage.outbound(requestCase.id(), sent.gmailMessageId(), sent.fromAddress(), target.to(), target.subject(), body, now, agentId));
        draftUses.findFirstByCaseIdAndAgentIdAndSentAtIsNullOrderByDraftedAtDesc(requestCase.id(), agentId)
            .ifPresent(draft -> draft.sent(reply.id(), body, now));
        requestCase.touch(now);
        record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.REPLY_SENT, agentId, null, null, "Reply sent to " + target.to(), now));
        return detail(requestCase, agentId);
    }

    /** An attachment on one of this agent's cases. */
    @Transactional(readOnly = true)
    public CaseAttachment attachment(String caseNumber, String agentId, UUID attachmentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        return attachments.findByIdAndCaseId(attachmentId, requestCase.id()).orElseThrow(() -> new CaseNotFoundException(caseNumber));
    }

    @Transactional
    public CaseDetail flag(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (!flags.existsByCaseIdAndAgentId(requestCase.id(), agentId)) {
            Instant now = clock.instant();
            flags.save(new CaseFlag(requestCase.id(), agentId, now));
            record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.FLAGGED, agentId, null, null, null, now));
        }
        return detail(requestCase, agentId);
    }

    @Transactional
    public CaseDetail unflag(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (flags.deleteByCaseIdAndAgentId(requestCase.id(), agentId) > 0) {
            record(requestCase, new CaseEvent(requestCase.id(), CaseEventType.UNFLAGGED, agentId, null, null, null, clock.instant()));
        }
        return detail(requestCase, agentId);
    }

    /** The agent's open case, for work kept beside it such as meeting notes. A closed case is refused. */
    @Transactional(readOnly = true)
    public RequestCase openCase(String caseNumber, String agentId) {
        return loadOpen(caseNumber, agentId);
    }

    /** Whether this is the caller's own case. An administrator reading a case in their legal entity is not its agent. */
    public boolean isAssignedTo(RequestCase requestCase, String agentId) {
        return requestCase.assignedTo(callerUserId(agentId));
    }

    /** Puts a meeting note change on the case timeline and the audit outbox, in the caller's transaction. */
    @Transactional
    public void recordMeetingEvent(RequestCase requestCase, String agentId, CaseEventType type, String note) {
        Instant now = clock.instant();
        requestCase.touch(now);
        record(requestCase, new CaseEvent(requestCase.id(), type, agentId, null, null, note, now));
    }

    private void recordInbound(RequestCase requestCase, MailMessage mail) {
        messages.save(CaseMessage.inbound(requestCase.id(), mail));
        for (MailMessage.Attachment attachment : mail.attachments()) {
            attachments.save(new CaseAttachment(requestCase.id(), mail.id(), attachment, mail.receivedAt()));
        }
    }

    private void record(RequestCase requestCase, CaseEvent event) {
        CaseEvent saved = events.save(event);
        auditOutbox.save(new AuditOutbox(saved, requestCase.clientRef()));
    }

    /**
     * A timeline entry audited as a specific action. The timeline keeps its event type, so the previous release still
     * reads every entry; only the audit record says which kind of edit it was.
     */
    private void record(RequestCase requestCase, CaseEvent event, String action, String origin) {
        CaseEvent saved = events.save(event);
        auditOutbox.save(new AuditOutbox(saved, requestCase.clientRef(), action, origin));
    }

    private void addRequirements(RequestCase requestCase) {
        List<RequirementCode> codes = RequirementCode.forCategory(requestCase.category());
        for (int i = 0; i < codes.size(); i++) {
            requirements.save(new CaseRequirement(requestCase.id(), codes.get(i), i));
        }
    }

    /**
     * The User Management id cases are assigned by. A deployed request always has one: the staff guard refuses a request
     * whose live check returns none. The local header sign-in and tests have none, so get one made from their agent id.
     */
    private UUID callerUserId(String agentId) {
        return staffReads.userId().orElseGet(() -> UUID.nameUUIDFromBytes(("local-agent:" + agentId).getBytes(StandardCharsets.UTF_8)));
    }

    /** The calling agent's User Management id, read during their request for intake to use later. */
    public UUID assigneeFor(String agentId) {
        return callerUserId(agentId);
    }

    private String nextCaseNumber(Instant now) {
        return "CASE-%d-%d".formatted(now.atZone(ZoneOffset.UTC).getYear(), cases.nextCaseSequence());
    }

    private RequestCase load(String caseNumber, String agentId) {
        RequestCase requestCase = cases.findByCaseNumber(caseNumber)
            .filter(found -> staffReads.isAdministrator() || found.assignedTo(callerUserId(agentId)))
            .orElseThrow(() -> new CaseNotFoundException(caseNumber));
        if (staffReads.isAdministrator()) {
            if (!staffReads.canReadClient(requestCase.clientRef())) throw new CaseNotFoundException(caseNumber);
        } else requireClientAccess(agentId, requestCase.clientRef());
        return requestCase;
    }

    private RequestCase loadOpen(String caseNumber, String agentId) {
        RequestCase requestCase = load(caseNumber, agentId);
        if (requestCase.status().isTerminal()) {
            throw new CaseLockedException(caseNumber, requestCase.status());
        }
        return requestCase;
    }

    private void requireClientAccess(String agentId, String clientRef) {
        if (!clientAccess.mayActFor(agentId, clientRef)) {
            throw new CaseAccessDeniedException(agentId, clientRef);
        }
    }

    private CaseView view(RequestCase requestCase, boolean flaggedByMe, boolean requirementsOutstanding, PriorityMatch priority) {
        return new CaseView(requestCase, flaggedByMe, policy.nextStatuses(requestCase.status()), requirementsOutstanding, priority,
            CaseDeadlines.state(requestCase.status(), requestCase.dueAt(), clock.instant()));
    }

    private CaseDetail detail(RequestCase requestCase, String agentId) {
        boolean flagged = flags.existsByCaseIdAndAgentId(requestCase.id(), agentId);
        List<CaseRequirement> checklist = requirements.findByCaseIdOrderByPositionAsc(requestCase.id());
        boolean outstanding = checklist.stream().anyMatch(r -> r.status() == RequirementStatus.PENDING);
        List<CaseAttachment> files = attachments.findByCaseIdOrderByReceivedAtAsc(requestCase.id());
        PriorityMatch priority = staffReads.isAdministrator() ? null
            : ranks(List.of(requestCase), agentId, priorities.rulesFor(agentId).rules()).get(requestCase.id());
        return new CaseDetail(
            view(requestCase, flagged, outstanding, priority),
            events.findByCaseIdOrderByOccurredAtAsc(requestCase.id()),
            checklist,
            messages.findByCaseIdOrderByOccurredAtAsc(requestCase.id()),
            files,
            files.isEmpty() ? List.of() : readings.findByAttachmentIdIn(files.stream().map(CaseAttachment::id).toList()),
            repeatOf(requestCase, agentId).orElse(null),
            requestCase.mergedIntoId() == null ? null : cases.findById(requestCase.mergedIntoId()).map(RequestCase::caseNumber).orElse(null));
    }

    /** Only the case's own agent is offered a merge; an administrator reading it is not. */
    private Optional<RepeatCases.Suggestion> repeatOf(RequestCase requestCase, String agentId) {
        if (requestCase.status().isTerminal() || !requestCase.assignedTo(callerUserId(agentId))) {
            return Optional.empty();
        }
        List<RequestCase> others = cases.findByAssignedUserIdAndClientRefAndCategoryAndStatusNotIn(
            requestCase.assignedUserId(), requestCase.clientRef(), requestCase.category(), CLOSED);
        Set<UUID> dismissed = dismissals.findByCaseId(requestCase.id()).stream().map(RepeatDismissal::otherCaseId).collect(Collectors.toSet());
        return RepeatCases.find(requestCase, others, dismissed);
    }

    private static String count(int n, String thing) {
        return n + " " + thing + (n == 1 ? "" : "s");
    }

    /** The case's details field: the email itself, kept within the column's practical size. */
    private static String caseDetails(MailMessage mail) {
        String body = mail.bodyText() == null || mail.bodyText().isBlank() ? "(The email has no text.)" : mail.bodyText().strip();
        return truncate(body, 5000);
    }

    private static String classificationNote(Classification classification) {
        String by = Classification.KEYWORD_RULES.equals(classification.classifiedBy())
            ? "keyword rules"
            : classification.classifiedBy();
        String note = "Classified as %s by %s (confidence %.2f)".formatted(label(classification.category()), by, classification.confidence());
        if (classification.reason() != null && !classification.reason().isBlank()) {
            note += ": " + classification.reason();
        }
        if (classification.needsReview()) {
            note += ". Please confirm the category.";
        }
        return truncate(note, MAX_NOTE);
    }

    private static String label(RequestCategory category) {
        return switch (category) {
            case PERSONAL_DETAILS_CHANGE -> "Personal details change";
            case TRANSACTION_DISPUTE -> "Transaction dispute";
            case GENERAL_ENQUIRY -> "General enquiry";
        };
    }

    /** A day in Singapore, as on the timeline: "4 Nov 2026". */
    private static String day(Instant at) {
        return at == null ? "none" : java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
            .format(at.atZone(java.time.ZoneId.of("Asia/Singapore")));
    }

    private static String statusLabel(RequirementStatus status) {
        return switch (status) {
            case PENDING -> "pending";
            case RECEIVED -> "received";
            case NOT_APPLICABLE -> "not applicable";
        };
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }

    /** Where a reply goes and what it threads under. {@code inReplyTo} may be null. */
    public record ReplyTarget(String to, String subject, String threadId, String inReplyTo) {
    }

    /** What the mailbox reported after sending. */
    public record SentMail(String gmailMessageId, String fromAddress) {
    }
}
