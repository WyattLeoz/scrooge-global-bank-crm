package com.scrooge.crm.clientrequest.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.CaseLockedException;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CreateCaseCommand;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.mailbox.CredentialCipherPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxOAuthState;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxOAuthStateRepository;
import com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNote;
import com.scrooge.crm.clientrequest.domain.meetings.CaseMeetingNoteRepository;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingFacts;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingNoteStore;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceConnection;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceConnectionRepository;
import com.scrooge.crm.clientrequest.domain.meetings.StatementType;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The meeting-note migrations apply in order, and a meeting note changes the timeline and audit outbox with it. */
@SpringBootTest
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class MeetingNotesIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static final String QUOTE = "my card is still with me, I just do not recognise the charge";
    static final CaseMeetingNote.Meeting MEETING = new CaseMeetingNote.Meeting(
        "0d6f8c1a-2b3e-4f5a-9c7d-1e2f3a4b5c6d", "evt-1", "Call with Jane", Instant.parse("2026-10-03T02:00:00Z"), 600, null);
    static final MeetingFacts FACTS = new MeetingFacts("Client does not recognise a charge.",
        List.of(new MeetingFacts.Statement(StatementType.CARD_STATUS, QUOTE, 42)), List.of("89.90"), List.of(), List.of());

    @Autowired
    CaseService cases;

    @Autowired
    MeetingNoteStore store;

    @Autowired
    CaseMeetingNoteRepository notes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MeetingSourceConnectionRepository connections;

    @Autowired
    MailboxOAuthStateRepository states;

    private String newCase(String agent) {
        return cases.create(new CreateCaseCommand(RequestCategory.TRANSACTION_DISPUTE, "Jane Tan", "CLI-2001", "Charged twice"), agent)
            .view().requestCase().caseNumber();
    }

    @Test
    void addingANoteWritesTimelineAndAuditAndReadsTheFactsBack() {
        String number = newCase("meet-agent-1");

        MeetingNoteStore.Saved saved = store.add(number, "meet-agent-1", MEETING, FACTS, "test-model");

        assertThat(saved.created()).isTrue();
        assertThat(saved.note().facts()).isEqualTo(FACTS);
        assertThat(jdbc.queryForObject("select provider from client_request.case_meeting_note where id = ?", String.class,
            saved.note().id())).isEqualTo("NOTETAKER");
        assertThat(jdbc.queryForList("select action from client_request.audit_outbox where case_id = ? order by action",
            String.class, saved.note().caseId())).contains("CASE_MEETING_NOTE_ADDED");
        assertThat(jdbc.queryForObject("select count(*) from client_request.case_event where case_id = ? and event_type = 'MEETING_NOTE_ADDED'",
            Integer.class, saved.note().caseId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select note from client_request.case_event where case_id = ? and event_type = 'MEETING_NOTE_ADDED'",
            String.class, saved.note().caseId())).isEqualTo("Meeting 'Call with Jane' of 3 Oct 2026 added");
    }

    @Test
    void addingTheSameMeetingTwiceKeepsOneNoteAndOneEvent() {
        String number = newCase("meet-agent-2");

        MeetingNoteStore.Saved first = store.add(number, "meet-agent-2", MEETING, FACTS, "test-model");
        MeetingNoteStore.Saved second = store.add(number, "meet-agent-2", MEETING, FACTS, "test-model");

        assertThat(second.created()).isFalse();
        assertThat(second.note().id()).isEqualTo(first.note().id());
        assertThat(jdbc.queryForObject("select count(*) from client_request.case_event where case_id = ? and event_type = 'MEETING_NOTE_ADDED'",
            Integer.class, first.note().caseId())).isEqualTo(1);
    }

    @Test
    void removingANoteIsASoftDeleteWithItsOwnEvent() {
        String number = newCase("meet-agent-3");
        CaseMeetingNote note = store.add(number, "meet-agent-3", MEETING, FACTS, "test-model").note();

        store.remove(number, "meet-agent-3", note.id());

        assertThat(notes.findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(note.caseId())).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from client_request.case_meeting_note where id = ? and removed_at is not null",
            Integer.class, note.id())).isEqualTo(1);
        assertThat(jdbc.queryForList("select action from client_request.audit_outbox where case_id = ?", String.class, note.caseId()))
            .contains("CASE_MEETING_NOTE_REMOVED");
        String removed = jdbc.queryForObject("select note from client_request.case_event where case_id = ? and event_type = 'MEETING_NOTE_REMOVED'",
            String.class, note.caseId());
        assertThat(removed).isEqualTo("Meeting 'Call with Jane' of 3 Oct 2026 removed").doesNotContain(note.id().toString());
    }

    @Test
    void aNoteTheLastReleaseAddedFromFirefliesIsStillRead() {
        String number = newCase("meet-agent-6");
        CaseMeetingNote added = store.add(number, "meet-agent-6", MEETING, FACTS, "test-model").note();
        jdbc.update("""
            insert into client_request.case_meeting_note (id, case_id, provider, external_meeting_id, title, started_at, source_url,
                summary, facts, model_id, added_by, added_at)
            select gen_random_uuid(), case_id, 'FIREFLIES', 'ff-1', 'Fireflies call', started_at, 'https://app.fireflies.ai/view/ff-1',
                summary, facts, model_id, added_by, added_at
            from client_request.case_meeting_note where id = ?""", added.id());

        assertThat(notes.findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(added.caseId()))
            .extracting(CaseMeetingNote::provider).containsExactlyInAnyOrder("NOTETAKER", "FIREFLIES");
        assertThatThrownBy(() -> jdbc.update("update client_request.case_meeting_note set provider = 'ZOOM' where id = ?", added.id()))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aCalendarConnectionIsStoredOnlyOncePerAgent() {
        CredentialCipherPort.Encrypted sealed = new CredentialCipherPort.Encrypted("sealed", "k1");
        Instant now = Instant.parse("2026-10-03T02:00:00Z");
        connections.saveAndFlush(MeetingSourceConnection.connect("cal-agent-1", MeetingSourceConnection.GOOGLE_CALENDAR, sealed, "cal@example.com", null, now));

        MeetingSourceConnection calendar = connections
            .findByAgentIdAndProviderAndDisconnectedAtIsNull("cal-agent-1", MeetingSourceConnection.GOOGLE_CALENDAR).orElseThrow();
        assertThat(calendar.accountEmail()).isEqualTo("cal@example.com");
        assertThat(calendar.needsReauth()).isFalse();
        assertThatThrownBy(() -> connections.saveAndFlush(
            MeetingSourceConnection.connect("cal-agent-1", MeetingSourceConnection.GOOGLE_CALENDAR, sealed, "again@example.com", null, now)))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Transactional
    void aStateStartedForOneSourceCannotBeSpentForTheOther() {
        states.saveAndFlush(new MailboxOAuthState("hash-cal", "cal-agent-2", "binding-hash", new CredentialCipherPort.Encrypted("v", "k1"),
            MailboxAuthorizationPort.Purpose.CALENDAR, Instant.parse("2026-10-03T02:00:00Z"), Instant.parse("2026-10-03T02:10:00Z")));
        Instant now = Instant.parse("2026-10-03T02:01:00Z");

        assertThat(states.consume("hash-cal", MailboxAuthorizationPort.Purpose.GMAIL, now)).isZero();
        assertThat(states.consume("hash-cal", MailboxAuthorizationPort.Purpose.CALENDAR, now)).isEqualTo(1);
        assertThat(states.consume("hash-cal", MailboxAuthorizationPort.Purpose.CALENDAR, now)).isZero();
    }

    @Test
    void aClosedCaseRefusesNewNotes() {
        String number = newCase("meet-agent-4");
        cases.changeStatus(number, "meet-agent-4", CaseStatus.REJECTED, "Duplicate request");

        assertThatThrownBy(() -> store.add(number, "meet-agent-4", MEETING, FACTS, "test-model"))
            .isInstanceOf(CaseLockedException.class);
    }

    @Test
    void noColumnHoldsAWholeTranscriptLine() {
        String number = newCase("meet-agent-5");
        store.add(number, "meet-agent-5", MEETING, FACTS, "test-model");
        // Only the quote the checks kept may appear; a transcript line the checks dropped must not appear anywhere.
        String dropped = "this sentence was in the recording but not kept";

        List<String> columns = jdbc.queryForList("""
            select table_name || '.' || column_name from information_schema.columns
            where table_schema = 'client_request' and data_type in ('text', 'character varying', 'jsonb')""", String.class);

        assertThat(columns).isNotEmpty().allSatisfy(column -> {
            String[] parts = column.split("[.]");
            Integer hits = jdbc.queryForObject("select count(*) from client_request." + parts[0] + " where " + parts[1] + "::text like ?",
                Integer.class, "%" + dropped + "%");
            assertThat(hits).as(column).isZero();
        });
    }
}
