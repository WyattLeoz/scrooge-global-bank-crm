package com.scrooge.crm.meetingcopilot.domain.review;

import com.scrooge.crm.meetingcopilot.domain.access.AgentClientAccessService;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentGenerationPort;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocumentRepository;
import com.scrooge.crm.meetingcopilot.domain.generation.GenerationRequest;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingNotFoundException;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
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

    private final Clock clock;
    private final DocumentReviewPolicy policy;
    private final AgentClientAccessService accessControl;
    private final MeetingRepository meetings;
    private final GeneratedDocumentRepository documents;
    private final SourceReferenceRepository sourceReferences;
    private final ContextItemRepository contextItems;
    private final DocumentGenerationPort generator;
    private final CopilotEventService auditEvents;

    public DocumentReviewService(
            Clock clock, AgentClientAccessService accessControl, MeetingRepository meetings,
            GeneratedDocumentRepository documents, SourceReferenceRepository sourceReferences,
            ContextItemRepository contextItems, DocumentGenerationPort generator, CopilotEventService auditEvents) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.policy = new DocumentReviewPolicy();
        this.accessControl = Objects.requireNonNull(accessControl, "accessControl");
        this.meetings = Objects.requireNonNull(meetings, "meetings");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.sourceReferences = Objects.requireNonNull(sourceReferences, "sourceReferences");
        this.contextItems = Objects.requireNonNull(contextItems, "contextItems");
        this.generator = Objects.requireNonNull(generator, "generator");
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
        String body = generator.generate(new GenerationRequest(
                previous.kind(), authorized.meeting().title(), authorized.meeting().scheduledStart(), items));

        GeneratedDocument next = GeneratedDocument.regenerate(UUID.randomUUID(), previous, newStatus, body, clock.instant());
        GeneratedDocument saved = documents.save(next);

        List<SourceReference> newReferences = items.stream()
                .map(item -> SourceReference.trace(
                        UUID.randomUUID(), saved.id(), item.id(), item.sourceKind(),
                        item.sourceRef(), item.occurredAt(), clock.instant()))
                .toList();
        sourceReferences.saveAll(newReferences);

        auditEvents.record(agentId, saved.meetingId(), authorized.meeting().clientId(), "DOCUMENT_REGENERATED", CopilotEventOutcome.SUCCEEDED, null);

        return saved;
    }

    private Authorized authorize(UUID agentId, UUID documentId) {
        GeneratedDocument document = documents.findById(documentId).orElseThrow(() -> new DocumentNotFoundException(documentId));
        Meeting meeting = meetings.findById(document.meetingId()).orElseThrow(() -> new MeetingNotFoundException(document.meetingId()));
        accessControl.authorize(agentId, meeting.clientId());
        return new Authorized(document, meeting);
    }

    private record Authorized(GeneratedDocument document, Meeting meeting) {
    }
}
