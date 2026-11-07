package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.memory.ClientAgendaService;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetaker;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetakerRepository;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V20 applies on top of V1 to V19. A bot sent to a meeting is recorded with who confirmed consent and when, audited with
 * no case and nothing said, and its transcript comes due for deletion when it is stopped or 48 hours after its meeting.
 */
@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class NotetakerIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static final String MEET = "https://meet.google.com/abc-defg-hij";

    @MockitoBean
    NotetakerPort notetaker;

    @MockitoBean
    ClientAgendaService agenda;

    @Autowired
    NotetakerService notetakers;

    @Autowired
    MeetingNotetakerRepository rows;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void sendingRecordsWhoConfirmedConsentAndWhenAndStoppingIsAuditedAndDueForDeletion() {
        Instant starts = Instant.now().plus(Duration.ofMinutes(5));
        when(notetaker.isEnabled()).thenReturn(true);
        when(agenda.joinable("nt-agent-1", "evt-it-1", "c-1")).thenReturn(Optional.of(new ClientAgendaService.Joinable(
            new ClientAgendaService.Meeting("evt-it-1", "Portfolio review", starts, starts.plus(Duration.ofMinutes(45)), "c-1",
                "Amelia Tan", true, null), MEET, 1)));
        when(notetaker.send(MEET)).thenReturn("101");

        NotetakerView view = notetakers.send("nt-agent-1", "evt-it-1", "c-1", true);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM client_meeting_notetaker WHERE id = ?", view.id());
        assertThat(row).containsEntry("bot_id", "101").containsEntry("status", "JOINING")
            .containsEntry("consent_confirmed_by", "nt-agent-1").containsEntry("client_id", "c-1");
        assertThat(row.get("consent_confirmed_at")).isNotNull().isEqualTo(row.get("sent_at"));
        assertThat(row.keySet()).containsExactlyInAnyOrder("id", "agent_id", "event_id", "client_id", "bot_id", "status",
            "consent_confirmed_by", "consent_confirmed_at", "sent_at", "ended_at", "purged_at", "joined_at", "seen_at", "delete_requested_at");
        assertThat(row.get("joined_at")).isNull();

        when(notetaker.status("101")).thenReturn(NotetakerPort.BotStatus.IN_CALL);
        notetakers.refresh("nt-agent-1");
        assertThat(rows.findById(view.id()).orElseThrow().status()).isEqualTo(MeetingNotetaker.Status.IN_CALL);
        assertThat(rows.findById(view.id()).orElseThrow().joinedAt()).isNotNull();

        notetakers.stop("nt-agent-1", view.id());

        assertThat(jdbc.queryForList("SELECT action FROM audit_outbox WHERE actor_id = 'nt-agent-1' AND case_id IS NULL "
            + "AND client_id = 'c-1' ORDER BY occurred_at", String.class))
            .containsExactly("CASE_CLIENT_MEMORY_NOTETAKER_SENT", "CASE_CLIENT_MEMORY_NOTETAKER_STOPPED");
        when(notetaker.purge("101")).thenReturn(true);
        assertThat(notetakers.purgeDue()).isEqualTo(1);
        assertThat(rows.findById(view.id()).orElseThrow().purgedAt()).isNotNull();
        assertThat(notetakers.purgeDue()).isZero();
        // The service deleted it, so the system is the actor, with why as the reason.
        assertThat(jdbc.queryForList("SELECT actor_id || '/' || reason_code FROM audit_outbox WHERE client_id = 'c-1' "
            + "AND action = 'CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED'", String.class))
            .containsExactly("system/NOTETAKER_STOPPED");
    }

    @Test
    void transcriptsComeDueWhenStoppedOrFortyEightHoursAfterTheirMeeting() {
        Instant now = Instant.now();
        UUID stopped = insert("nt-agent-2", "evt-stopped", "STOPPED", now.minusSeconds(600), now.minusSeconds(300), null);
        UUID endedLongAgo = insert("nt-agent-2", "evt-old", "ENDED", now.minus(Duration.ofHours(52)), now.minus(Duration.ofHours(49)), null);
        UUID endedToday = insert("nt-agent-2", "evt-today", "ENDED", now.minus(Duration.ofHours(3)), now.minus(Duration.ofHours(2)), null);
        UUID neverLeft = insert("nt-agent-2", "evt-stuck", "IN_CALL", now.minus(Duration.ofHours(50)), null, null);
        UUID deleted = insert("nt-agent-2", "evt-gone", "ENDED", now.minus(Duration.ofHours(60)), now.minus(Duration.ofHours(59)),
            now.minus(Duration.ofHours(58)));

        List<UUID> due = rows.findToPurge(now.minus(Duration.ofHours(48)), Limit.of(50)).stream().map(MeetingNotetaker::id).toList();

        assertThat(due).contains(stopped, endedLongAgo, neverLeft).doesNotContain(endedToday, deleted);
        assertThat(rows.findByAgentIdAndStatusInAndSentAtAfterOrderBySentAtDesc("nt-agent-2", MeetingNotetaker.Status.LIVE,
            now.minus(Duration.ofDays(1)), Limit.of(10))).isEmpty();
    }

    @Test
    void oneBotPerAgentAndMeetingAndOnlyKnownStatuses() {
        Instant now = Instant.now();
        insert("nt-agent-3", "evt-1", "JOINING", now, null, null);

        assertThatThrownBy(() -> insert("nt-agent-3", "evt-1", "JOINING", now, null, null))
            .isInstanceOf(DataIntegrityViolationException.class);
        insert("nt-agent-4", "evt-1", "JOINING", now, null, null);
        assertThatThrownBy(() -> insert("nt-agent-3", "evt-2", "RECORDING", now, null, null))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID insert(String agentId, String eventId, String status, Instant sentAt, Instant endedAt, Instant purgedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client_meeting_notetaker (id, agent_id, event_id, client_id, bot_id, status, consent_confirmed_by,
                consent_confirmed_at, sent_at, ended_at, purged_at)
            VALUES (?, ?, ?, 'c-1', ?, ?, ?, ?, ?, ?, ?)""", id, agentId, eventId, "bot-" + id, status, agentId,
            Timestamp.from(sentAt), Timestamp.from(sentAt), endedAt == null ? null : Timestamp.from(endedAt),
            purgedAt == null ? null : Timestamp.from(purgedAt));
        return id;
    }
}
