package com.scrooge.crm.meetingcopilot.domain.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Invariants 2 and 3, with a stub {@link DocumentGenerationPort} lambda and
 * Mockito repositories: every produced document is READY_FOR_REVIEW, never
 * APPROVED, and carries one {@link SourceReference} per contributing item -
 * the Phase 5 exit criterion for this unit tier.
 */
class MeetingPackServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final SourceReferenceRepository sourceReferences = mock(SourceReferenceRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600),
                MeetingOrigin.CRM, null, NOW);
    }

    private static ContextItem item(int ordinal) {
        return ContextItem.select(
                UUID.randomUUID(), UUID.randomUUID(), SourceKind.CRM_NOTE, "note-" + ordinal,
                NOW.minus(Duration.ofDays(1)), "Content " + ordinal, "hash-" + ordinal, ordinal);
    }

    @Test
    void generatePackWritesBothDocumentsReadyForReviewNeverApproved() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        List<ContextItem> items = List.of(item(0), item(1));

        when(documents.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        MeetingPackService service = new MeetingPackService(clock, request -> "stub body", documents, sourceReferences, events);

        List<GeneratedDocument> pack = service.generatePack(new ClientAccessGrant(agentId, clientId), meeting, items);

        assertThat(pack).extracting(GeneratedDocument::kind)
                .containsExactly(DocumentKind.MEETING_BRIEF, DocumentKind.TALKING_POINTS);
        assertThat(pack).extracting(GeneratedDocument::status).containsOnly(DocumentStatus.READY_FOR_REVIEW);

        UUID packId = pack.get(0).packId();
        assertThat(pack).extracting(GeneratedDocument::packId).containsOnly(packId);
    }

    @Test
    void generatePackRecordsOneSourceReferencePerContributingItem() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);
        List<ContextItem> items = List.of(item(0), item(1), item(2));

        when(documents.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        MeetingPackService service = new MeetingPackService(clock, request -> "stub body", documents, sourceReferences, events);

        service.generatePack(new ClientAccessGrant(agentId, clientId), meeting, items);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SourceReference>> captor = ArgumentCaptor.forClass(List.class);
        verify(sourceReferences, times(2)).saveAll(captor.capture());
        for (List<SourceReference> saved : captor.getAllValues()) {
            assertThat(saved).hasSameSizeAs(items);
        }
    }

    @Test
    void generateFollowUpProducesAReadyForReviewEmailDraft() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        when(documents.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        MeetingPackService service = new MeetingPackService(clock, request -> "stub body", documents, sourceReferences, events);

        GeneratedDocument followUp = service.generateFollowUp(
                new ClientAccessGrant(agentId, clientId), meeting, "Client wants a portfolio summary sent over.");

        assertThat(followUp.kind()).isEqualTo(DocumentKind.FOLLOW_UP_EMAIL);
        assertThat(followUp.status()).isEqualTo(DocumentStatus.READY_FOR_REVIEW);
    }

    @Test
    void generateFollowUpRecordsNoSourceReferencesSinceNotesAreNotARetrievedRecord() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(agentId, clientId);

        when(documents.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        MeetingPackService service = new MeetingPackService(clock, request -> "stub body", documents, sourceReferences, events);

        service.generateFollowUp(new ClientAccessGrant(agentId, clientId), meeting, "Client wants a portfolio summary sent over.");

        verify(sourceReferences).saveAll(List.of());
    }
}
