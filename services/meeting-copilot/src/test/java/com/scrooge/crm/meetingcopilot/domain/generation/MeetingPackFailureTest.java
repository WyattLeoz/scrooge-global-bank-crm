package com.scrooge.crm.meetingcopilot.domain.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Invariant 5, forced: a throwing {@link DocumentGenerationPort} must not
 * fail the whole pack. The Phase 8 exit criterion for
 * {@link MeetingPackService}.
 */
class MeetingPackFailureTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final SourceReferenceRepository sourceReferences = mock(SourceReferenceRepository.class);
    private final CopilotEventService events = mock(CopilotEventService.class);

    @Test
    void aThrowingGenerationPortYieldsAGenerationFailedDocumentInsteadOfAnException() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Meeting meeting = Meeting.schedule(UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
        ContextItem item = ContextItem.select(
                UUID.randomUUID(), UUID.randomUUID(), SourceKind.CRM_NOTE, "note-1", NOW, "content", "hash", 0);

        when(documents.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        MeetingPackService service = new MeetingPackService(
                clock,
                request -> {
                    throw new RuntimeException("model unavailable");
                },
                documents, sourceReferences, events);

        List<GeneratedDocument> pack = service.generatePack(new ClientAccessGrant(agentId, clientId), meeting, List.of(item));

        assertThat(pack).extracting(GeneratedDocument::status).containsOnly(DocumentStatus.GENERATION_FAILED);
        verify(events, org.mockito.Mockito.times(2)).record(
                eq(agentId), eq(meeting.id()), eq(clientId), eq("PACK_GENERATION_FAILED"), eq(CopilotEventOutcome.FAILED), any());
        verify(sourceReferences, org.mockito.Mockito.never()).saveAll(any());
    }
}
