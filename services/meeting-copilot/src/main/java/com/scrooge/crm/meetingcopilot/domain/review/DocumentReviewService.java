package com.scrooge.crm.meetingcopilot.domain.review;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessService;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatCompletionPort;
import com.scrooge.crm.meetingcopilot.domain.conversation.CitationPolicy;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatTurnResult;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocumentRepository;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingBriefExportPort;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingBriefHtmlRenderer;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Agent-facing mutations on a {@link GeneratedDocument}: edit, regenerate,
 * approve. Every method authorizes agent-to-client access first, via the
 * document's owning meeting, before reading or writing anything else -
 * invariant 1 applies here exactly as it does to context assembly.
 *
 * <p>Legality of each transition is {@link DocumentReviewPolicy}'s alone;
 * this service never decides a status itself.
 */
@Service
public class DocumentReviewService {

    private static final Logger log = LoggerFactory.getLogger(DocumentReviewService.class);

    private com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope staffReads = com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope.NONE;

    @org.springframework.beans.factory.annotation.Autowired
    public void configureStaffReads(com.scrooge.crm.meetingcopilot.domain.access.StaffReadScope scope) { this.staffReads = scope; }

    private final Clock clock;
    private final DocumentReviewPolicy policy;
    private final AgentClientAccessService accessControl;
    private final MeetingRepository meetings;
    private final GeneratedDocumentRepository documents;
    private final SourceReferenceRepository sourceReferences;
    private final ContextItemRepository contextItems;
    private final ChatCompletionPort generator;
    private final MeetingBriefExportPort exportPort;
    private final CopilotEventService auditEvents;

    public DocumentReviewService(
            Clock clock, AgentClientAccessService accessControl, MeetingRepository meetings,
            GeneratedDocumentRepository documents, SourceReferenceRepository sourceReferences,
            ContextItemRepository contextItems, ChatCompletionPort generator, MeetingBriefExportPort exportPort,
            CopilotEventService auditEvents) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.policy = new DocumentReviewPolicy();
        this.accessControl = Objects.requireNonNull(accessControl, "accessControl");
        this.meetings = Objects.requireNonNull(meetings, "meetings");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.sourceReferences = Objects.requireNonNull(sourceReferences, "sourceReferences");
        this.contextItems = Objects.requireNonNull(contextItems, "contextItems");
        this.generator = Objects.requireNonNull(generator, "generator");
        this.exportPort = Objects.requireNonNull(exportPort, "exportPort");
        this.auditEvents = Objects.requireNonNull(auditEvents, "auditEvents");
    }

    /**
     * Reads {@code documentId} after confirming agent-to-client access.
     *
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this document's client
     */
    public GeneratedDocument get(UUID agentId, UUID documentId) {
        return authorize(agentId, documentId).document();
    }

    /**
     * The traced sources behind {@code documentId} (invariant 3), after
     * confirming agent-to-client access.
     *
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this document's client
     */
    public List<SourceReference> sources(UUID agentId, UUID documentId) {
        authorize(agentId, documentId);
        return sourceReferences.findByDocumentId(documentId);
    }

    /**
     * Renders {@code documentId}'s current body to a real PDF (spec point 9 -
     * never a fake success; a rendering failure surfaces as
     * {@link com.scrooge.crm.meetingcopilot.domain.generation.PdfExportFailedException}).
     *
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this document's client
     */
    public byte[] exportToPdf(UUID agentId, UUID documentId) {
        GeneratedDocument document = authorize(agentId, documentId).document();
        return exportPort.exportToPdf(document, htmlFor(document));
    }

    private static String htmlFor(GeneratedDocument document) {
        String title = document.kind().name().replace('_', ' ');
        return MeetingBriefHtmlRenderer.toHtml(title, document.body());
    }

    /**
     * Applies an agent's edit to {@code documentId}.
     *
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this document's client
     * @throws IllegalDocumentTransitionException if the document's current status does not permit an edit
     */
    @Transactional
    public GeneratedDocument edit(UUID agentId, UUID documentId, String newBody) {
        Authorized authorized = authorize(agentId, documentId);
        DocumentStatus newStatus = policy.resultOfEdit(authorized.document().status());
        authorized.document().applyEdit(newBody, newStatus, clock.instant());
        GeneratedDocument saved = documents.save(authorized.document());
        auditEvents.record(agentId, saved.meetingId(), authorized.meeting().clientId(), "DOCUMENT_EDITED", CopilotEventOutcome.SUCCEEDED, null);
        return saved;
    }

    /**
     * Approves {@code documentId} - the only action that makes it eligible to
     * be shared with the client (invariant 2).
     *
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this document's client
     * @throws IllegalDocumentTransitionException if the document's current status does not permit approval
     */
    @Transactional
    public GeneratedDocument approve(UUID agentId, UUID documentId) {
        Authorized authorized = authorize(agentId, documentId);
        policy.resultOfApprove(authorized.document().status());
        authorized.document().approve(clock.instant());
        GeneratedDocument saved = documents.save(authorized.document());
        auditEvents.record(agentId, saved.meetingId(), authorized.meeting().clientId(), "DOCUMENT_APPROVED", CopilotEventOutcome.SUCCEEDED, null);
        return saved;
    }

    /**
     * Re-runs generation for {@code documentId} using the same context that
     * fed its current version (traced through {@code SourceReference}),
     * writing the result as a new version - it never mutates the version
     * being superseded, so an agent's prior edit is never silently lost.
     *
     * @throws com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException if the agent is not assigned this document's client
     * @throws IllegalDocumentTransitionException if the document's current status does not permit regeneration
     */
    @Transactional
    public GeneratedDocument regenerate(UUID agentId, UUID documentId) {
        Authorized authorized = authorize(agentId, documentId);
        GeneratedDocument previous = authorized.document();

        EditState supersededEditState = previous.wasEdited() ? EditState.EDITED : EditState.NOT_EDITED;
        DocumentStatus newStatus = policy.resultOfRegenerate(previous.status(), supersededEditState);

        List<ContextItem> items = sourceReferences.findByDocumentId(previous.id()).stream()
                .map(SourceReference::contextItemId)
                .map(id -> contextItems.findById(id).orElseThrow())
                .toList();
        String systemContext = ChatRequest.formatKnownContext(authorized.meeting(), items, clock.instant());
        ChatTurnResult result = generator.reply(ChatRequest.withoutTools(systemContext, List.of(), previous.kind().regenerationInstruction()));
        // No tools were offered, so the model has nothing to call - a ToolCallsRequested here
        // would be a provider bug, not a case this needs to recover from gracefully.
        // The context above is shown to the model with [KIND ref] tags, and a model can copy them into its answer.
        // The same policy that cleans a chat reply cleans this one, so no raw tag reaches the saved body or its PDF.
        CitationPolicy.Resolution resolution = CitationPolicy.resolve(((ChatTurnResult.FinalReply) result).content(), items);
        String body = resolution.text();
        if (resolution.inventedTagsStripped() > 0) {
            // The count only: a tag the model made up is a model fault worth noticing, and its text is not ours to log.
            log.warn("regenerated document carried {} invented source tag(s); stripped (document {})",
                    resolution.inventedTagsStripped(), previous.id());
        }

        GeneratedDocument next = GeneratedDocument.regenerate(UUID.randomUUID(), previous, newStatus, body, clock.instant());
        GeneratedDocument saved = documents.save(next);

        List<SourceReference> newReferences = items.stream()
                .map(item -> SourceReference.trace(
                        UUID.randomUUID(), saved.id(), item.id(), item.sourceKind(),
                        item.sourceRef(), item.occurredAt(), item.title(), item.sourceUrl(), clock.instant()))
                .toList();
        sourceReferences.saveAll(newReferences);

        auditEvents.record(agentId, saved.meetingId(), authorized.meeting().clientId(), "DOCUMENT_REGENERATED", CopilotEventOutcome.SUCCEEDED, null);

        return saved;
    }

    private Authorized authorize(UUID agentId, UUID documentId) {
        GeneratedDocument document = documents.findById(documentId).orElseThrow(() -> new DocumentNotFoundException(documentId));
        Meeting meeting = meetings.findById(document.meetingId()).orElseThrow(() -> new MeetingNotFoundException(document.meetingId()));
        if (staffReads.isAdministrator()) {
            if (!staffReads.canReadClient(meeting.clientId().toString())) throw new AccessDeniedException(agentId, meeting.clientId());
            return new Authorized(document, meeting);
        }
        // The same rule MeetingAccessService applies: a meeting's documents are its own Agent's, not every Agent
        // who happens to be assigned the client.
        if (!meeting.agentId().equals(agentId)) {
            throw new AccessDeniedException(agentId, meeting.clientId());
        }
        accessControl.authorize(agentId, meeting.clientId());
        return new Authorized(document, meeting);
    }

    private record Authorized(GeneratedDocument document, Meeting meeting) {
    }
}
