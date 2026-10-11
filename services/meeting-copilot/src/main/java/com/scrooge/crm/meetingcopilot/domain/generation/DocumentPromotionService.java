package com.scrooge.crm.meetingcopilot.domain.generation;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatService;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates invariants 2 and 3 for chat output: turns one assistant reply
 * into a reviewable {@link GeneratedDocument}, tracing it to every context
 * item the agentic retrieval loop actually cited while producing that reply
 * ({@code ChatService.citationsOf}) - not everything ever gathered for the
 * meeting, just what this specific answer used. Generation itself happens in
 * {@link ChatService}; this only packages an already-generated reply for
 * review.
 */
@Service
public class DocumentPromotionService {

    private final Clock clock;
    private final ChatService chatService;
    private final GeneratedDocumentRepository documents;
    private final SourceReferenceRepository sourceReferences;
    private final CopilotEventService auditEvents;

    public DocumentPromotionService(
            Clock clock, ChatService chatService, GeneratedDocumentRepository documents,
            SourceReferenceRepository sourceReferences, CopilotEventService auditEvents) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.chatService = Objects.requireNonNull(chatService, "chatService");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.sourceReferences = Objects.requireNonNull(sourceReferences, "sourceReferences");
        this.auditEvents = Objects.requireNonNull(auditEvents, "auditEvents");
    }

    /**
     * Promotes {@code messageId} - an assistant reply already in this
     * meeting's conversation - to a {@code READY_FOR_REVIEW} document of
     * {@code kind}, tracing it to whatever the conversation actually cited
     * while producing that reply.
     *
     * @throws IllegalArgumentException if {@code grant} was not issued for this meeting's client
     * @throws com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessageNotFoundException
     *         if {@code messageId} is not an assistant reply in this meeting's conversation
     */
    @Transactional
    public GeneratedDocument promote(ClientAccessGrant grant, Meeting meeting, UUID messageId, DocumentKind kind) {
        requireGrantMatches(grant, meeting);
        ConversationMessage message = chatService.requireAssistantMessage(meeting.id(), messageId);
        List<ContextItem> citedItems = chatService.citationsOf(messageId);

        Instant now = clock.instant();
        // Remember which chat the reply came from, so two documents of the same kind can be told apart on screen.
        GeneratedDocument document = documents.save(GeneratedDocument.generate(
                UUID.randomUUID(), meeting.id(), UUID.randomUUID(), kind, DocumentStatus.READY_FOR_REVIEW, message.content(),
                message.conversationId(), now));

        List<SourceReference> references = citedItems.stream()
                .map(item -> SourceReference.trace(
                        UUID.randomUUID(), document.id(), item.id(), item.sourceKind(), item.sourceRef(),
                        item.occurredAt(), item.title(), item.sourceUrl(), now))
                .toList();
        sourceReferences.saveAll(references);

        auditEvents.record(grant.agentId(), meeting.id(), grant.clientId(), "DOCUMENT_PROMOTED", CopilotEventOutcome.SUCCEEDED, kind.name());

        return document;
    }

    /** Every document generated for a meeting, across every promotion - backs the meeting detail/readiness read. */
    public List<GeneratedDocument> documentsOf(UUID meetingId) {
        return documents.findByMeetingId(meetingId);
    }

    private static void requireGrantMatches(ClientAccessGrant grant, Meeting meeting) {
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(meeting, "meeting");
        if (!grant.clientId().equals(meeting.clientId())) {
            throw new IllegalArgumentException("grant is not for this meeting's client");
        }
    }
}
