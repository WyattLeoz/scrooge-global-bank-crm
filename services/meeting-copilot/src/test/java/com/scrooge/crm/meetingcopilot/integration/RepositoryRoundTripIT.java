package com.scrooge.crm.meetingcopilot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEvent;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventRepository;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshotRepository;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessageRepository;
import com.scrooge.crm.meetingcopilot.domain.conversation.MeetingConversation;
import com.scrooge.crm.meetingcopilot.domain.conversation.MeetingConversationRepository;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocumentRepository;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves every Phase 2 repository round-trips through the real schema.
 *
 * <p>One meeting, one snapshot, one context item, one generated document,
 * one source reference and one event, persisted and read back - the exit
 * criterion for Phase 2. Business behaviour (selection, generation, review)
 * belongs to the phases that add it; this only proves the data model is
 * sound.
 *
 * <p>Assertions compare by ID rather than whole-entity equality: these
 * entities do not override {@code equals()}/{@code hashCode()} (matching
 * user-management's {@code CrmSession}, which does not either), and each
 * repository call runs in its own transaction, so two loads of the same row
 * are different Java instances.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class RepositoryRoundTripIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private MeetingRepository meetings;

    @Autowired
    private MeetingContextSnapshotRepository snapshots;

    @Autowired
    private ContextItemRepository contextItems;

    @Autowired
    private GeneratedDocumentRepository documents;

    @Autowired
    private SourceReferenceRepository sourceReferences;

    @Autowired
    private CopilotEventRepository events;

    @Autowired
    private MeetingConversationRepository conversations;

    @Autowired
    private ConversationMessageRepository messages;

    @Test
    void aMeetingRoundTripsWithItsSnapshotDocumentAndSourceReference() {
        Instant now = Instant.now();
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();

        Meeting meeting = meetings.save(Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                now.plus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS).plusSeconds(3600),
                MeetingOrigin.CRM, null, now));

        MeetingContextSnapshot snapshot = snapshots.save(MeetingContextSnapshot.build(
                UUID.randomUUID(), meeting.id(), now, 1, 42, now));

        ContextItem item = contextItems.save(ContextItem.select(
                UUID.randomUUID(), snapshot.id(), SourceKind.CRM_NOTE, "note-1",
                now, "Client asked about their portfolio.", "CRM note", null, "hash-1", 0));

        GeneratedDocument document = documents.save(GeneratedDocument.generate(
                UUID.randomUUID(), meeting.id(), UUID.randomUUID(), DocumentKind.MEETING_BRIEF,
                DocumentStatus.READY_FOR_REVIEW, "Draft brief body.", now));

        SourceReference reference = sourceReferences.save(SourceReference.trace(
                UUID.randomUUID(), document.id(), item.id(), item.sourceKind(), item.sourceRef(),
                item.occurredAt(), item.title(), item.sourceUrl(), now));

        CopilotEvent event = events.save(CopilotEvent.record(
                UUID.randomUUID(), agentId, meeting.id(), clientId, "PACK_GENERATED",
                CopilotEventOutcome.SUCCEEDED, null, now, "corr-" + UUID.randomUUID()));

        assertThat(meetings.findById(meeting.id()))
                .isPresent()
                .get()
                .extracting(Meeting::title)
                .isEqualTo("Quarterly review");

        assertThat(meetings.findByAgentIdAndScheduledStartAfterOrderByScheduledStartAsc(agentId, now))
                .extracting(Meeting::id)
                .containsExactly(meeting.id());

        assertThat(snapshots.findFirstByMeetingIdOrderByBuiltAtDesc(meeting.id()))
                .isPresent()
                .get()
                .extracting(MeetingContextSnapshot::id)
                .isEqualTo(snapshot.id());

        assertThat(contextItems.findBySnapshotIdOrderByOrdinalAsc(snapshot.id()))
                .extracting(ContextItem::id)
                .containsExactly(item.id());

        assertThat(documents.findByMeetingId(meeting.id()))
                .extracting(GeneratedDocument::id)
                .containsExactly(document.id());

        assertThat(sourceReferences.findByDocumentId(document.id()))
                .extracting(SourceReference::id)
                .containsExactly(reference.id());

        assertThat(events.findByMeetingIdOrderByOccurredAtAsc(meeting.id()))
                .extracting(CopilotEvent::id)
                .containsExactly(event.id());
    }

    @Test
    void aMeetingsConversationRoundTripsWithItsMessages() {
        Instant now = Instant.now();
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();

        Meeting meeting = meetings.save(Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                now.plus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS).plusSeconds(3600),
                MeetingOrigin.CRM, null, now));

        MeetingConversation conversation = conversations.save(MeetingConversation.start(UUID.randomUUID(), meeting.id(), now));

        ConversationMessage agentTurn = messages.save(ConversationMessage.write(
                UUID.randomUUID(), conversation.id(), MessageRole.AGENT, "What should I know?", 0, now));
        ConversationMessage assistantTurn = messages.save(ConversationMessage.write(
                UUID.randomUUID(), conversation.id(), MessageRole.ASSISTANT, "Here is a summary.", 1, now));

        assertThat(conversations.findByMeetingId(meeting.id()))
                .isPresent()
                .get()
                .extracting(MeetingConversation::id)
                .isEqualTo(conversation.id());

        assertThat(messages.findByConversationIdOrderByOrdinalAsc(conversation.id()))
                .extracting(ConversationMessage::id)
                .containsExactly(agentTurn.id(), assistantTurn.id());
    }
}
