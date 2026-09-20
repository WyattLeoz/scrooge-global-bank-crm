package com.scrooge.crm.meetingcopilot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItemRepository;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshotRepository;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingPackService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReferenceRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Phase 5 exit criterion: source traceability (invariant 3) survives a real
 * persistence round trip, not just an in-memory assertion. Uses the real
 * {@code MeetingPackService} bean, wired to the stub
 * {@code DocumentGenerationPort} - never a fake - so this proves the actual
 * persistence path.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class MeetingPackTraceabilityIT {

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
    private MeetingPackService meetingPackService;

    @Autowired
    private SourceReferenceRepository sourceReferences;

    @Test
    void sourceReferencesSurviveAPersistenceRoundTrip() {
        Instant now = Instant.now();
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();

        Meeting meeting = meetings.save(Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                now.plus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS).plusSeconds(3600),
                MeetingOrigin.CRM, null, now));

        MeetingContextSnapshot snapshot = snapshots.save(MeetingContextSnapshot.build(
                UUID.randomUUID(), meeting.id(), now, 1, 20, now));

        ContextItem item = contextItems.save(ContextItem.select(
                UUID.randomUUID(), snapshot.id(), SourceKind.CRM_NOTE, "note-1",
                now, "Client asked about their portfolio.", "hash-1", 0));

        List<GeneratedDocument> pack = meetingPackService.generatePack(
                new ClientAccessGrant(agentId, clientId), meeting, List.of(item));

        for (GeneratedDocument document : pack) {
            List<SourceReference> reloaded = sourceReferences.findByDocumentId(document.id());
            assertThat(reloaded).hasSize(1);
            assertThat(reloaded.get(0).contextItemId()).isEqualTo(item.id());
            assertThat(reloaded.get(0).sourceKind()).isEqualTo(SourceKind.CRM_NOTE);
            assertThat(reloaded.get(0).sourceRef()).isEqualTo("note-1");
        }
    }
}
