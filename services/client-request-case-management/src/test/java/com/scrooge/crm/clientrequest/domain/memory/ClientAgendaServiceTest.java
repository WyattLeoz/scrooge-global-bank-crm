package com.scrooge.crm.clientrequest.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.AgendaEvent;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetaker;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetakerRepository;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

class ClientAgendaServiceTest {

    static final Instant NOW = Instant.parse("2026-11-01T04:00:00Z");

    final ClientDirectoryPort directory = mock(ClientDirectoryPort.class);
    final CalendarAccessPort sources = mock(CalendarAccessPort.class);
    final CalendarPort calendar = mock(CalendarPort.class);
    final MeetingDebriefRepository debriefs = mock(MeetingDebriefRepository.class);
    final NotetakerPort notetaker = mock(NotetakerPort.class);
    final MeetingNotetakerRepository notetakers = mock(MeetingNotetakerRepository.class);
    final AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
    final ClientAgendaService service = new ClientAgendaService(directory, sources, calendar, debriefs, notetaker, notetakers,
        audits, TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void meetingsWithTheAgentsClientsAreMatchedByEmailSoonestFirst() {
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com"),
            new ClientContact("c-2", "Kenji Watanabe", "Kenji@Example.com"), new ClientContact("c-3", "No Email", null)));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
        when(calendar.agenda(eq("token"), eq(Set.of("amelia@example.com", "kenji@example.com")),
            eq(NOW.minus(ClientAgendaService.BEHIND)), eq(NOW.plus(ClientAgendaService.AHEAD))))
            .thenReturn(List.of(
                event("ended", NOW.minusSeconds(7200), NOW.minusSeconds(3600), "amelia@example.com"),
                event("now", NOW.minusSeconds(600), NOW.plusSeconds(1200), "kenji@example.com"),
                event("family", NOW.plusSeconds(86400), NOW.plusSeconds(90000), "kenji@example.com", "amelia@example.com")));

        ClientAgendaService.Agenda agenda = service.agenda("agent-1");

        assertThat(agenda.calendar()).isEqualTo(ClientAgendaService.CalendarStatus.OK);
        assertThat(agenda.upcoming()).extracting(ClientAgendaService.Meeting::eventId).containsExactly("now", "family", "family");
        assertThat(agenda.upcoming()).extracting(ClientAgendaService.Meeting::clientName)
            .containsExactly("Kenji Watanabe", "Amelia Tan", "Kenji Watanabe");
        assertThat(agenda.toDebrief()).extracting(ClientAgendaService.Meeting::eventId).containsExactly("ended");
    }

    @Test
    void meetingsThatEndedInTheLast48HoursAreToDebriefLatestFirstUntilTheAgentAnswers() {
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com"),
            new ClientContact("c-2", "Kenji Watanabe", "kenji@example.com")));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
        when(calendar.agenda(any(), any(), any(), any())).thenReturn(List.of(
            event("too-long-ago", NOW.minusSeconds(49 * 3600), NOW.minusSeconds(48 * 3600 + 60), "amelia@example.com"),
            event("yesterday", NOW.minusSeconds(26 * 3600), NOW.minusSeconds(25 * 3600), "kenji@example.com", "amelia@example.com"),
            event("this-morning", NOW.minusSeconds(4 * 3600), NOW.minusSeconds(3 * 3600), "amelia@example.com")));
        when(debriefs.findByAgentIdAndEventIdIn(eq("agent-1"), eq(Set.of("too-long-ago", "yesterday", "this-morning")))).thenReturn(List.of());

        assertThat(service.agenda("agent-1").toDebrief()).extracting(m -> m.eventId() + "/" + m.clientId())
            .containsExactly("this-morning/c-1", "yesterday/c-1", "yesterday/c-2");

        when(debriefs.findByAgentIdAndEventIdIn(eq("agent-1"), any())).thenReturn(List.of(
            new MeetingDebrief("agent-1", "yesterday", "c-2", MeetingDebrief.Outcome.DISMISSED, NOW),
            new MeetingDebrief("agent-1", "this-morning", "c-1", MeetingDebrief.Outcome.DEBRIEFED, NOW)));

        assertThat(service.agenda("agent-1").toDebrief()).extracting(m -> m.eventId() + "/" + m.clientId())
            .containsExactly("yesterday/c-1");
    }

    @Test
    void theFirstAnswerToADebriefPromptStandsAndIsAuditedWithItsOutcomeOnly() {
        service.record("agent-1", "evt-1", "c-1", MeetingDebrief.Outcome.DEBRIEFED);
        ArgumentCaptor<MeetingDebrief> saved = ArgumentCaptor.forClass(MeetingDebrief.class);
        verify(debriefs).saveAndFlush(saved.capture());
        assertThat(saved.getValue().outcome()).isEqualTo(MeetingDebrief.Outcome.DEBRIEFED);
        ArgumentCaptor<AuditOutbox> audit = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("CASE_CLIENT_MEMORY_DEBRIEF_ANSWERED");
        assertThat(audit.getValue().clientId()).isEqualTo("c-1");
        assertThat(audit.getValue().actorId()).isEqualTo("agent-1");
        assertThat(audit.getValue().reasonCode()).isEqualTo("DEBRIEFED");
        assertThat(audit.getValue().caseId()).isNull();
        assertThat(audit.getValue().occurredAt()).isEqualTo(NOW);

        MeetingDebriefRepository answered = mock(MeetingDebriefRepository.class);
        when(answered.existsByAgentIdAndEventIdAndClientId("agent-1", "evt-1", "c-1")).thenReturn(true);
        new ClientAgendaService(directory, sources, calendar, answered, notetaker, notetakers, audits,
            TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC))
            .record("agent-1", "evt-1", "c-1", MeetingDebrief.Outcome.DISMISSED);
        verify(answered, never()).saveAndFlush(any());
        verify(audits).save(any());

        MeetingDebriefRepository racing = mock(MeetingDebriefRepository.class);
        when(racing.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uq_client_meeting_debrief"));
        new ClientAgendaService(directory, sources, calendar, racing, notetaker, notetakers, audits,
            TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC))
            .record("agent-1", "evt-1", "c-1", MeetingDebrief.Outcome.DISMISSED);
    }

    @Test
    void anAddressTwoClientsShareIsLeftOut() {
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Tan Senior", "family@example.com"),
            new ClientContact("c-2", "Tan Junior", "family@example.com")));

        assertThat(service.agenda("agent-1").upcoming()).isEmpty();
        verifyNoInteractions(calendar);
    }

    @Test
    void aCalendarThatIsNotConnectedSaysSo() {
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com")));
        when(sources.calendarAccessToken("agent-1")).thenThrow(new MeetingSourceException.NotConnected("Connect Google Calendar to share your meetings"));

        ClientAgendaService.Agenda agenda = service.agenda("agent-1");

        assertThat(agenda.calendar()).isEqualTo(ClientAgendaService.CalendarStatus.NOT_CONNECTED);
        assertThat(agenda.message()).isEqualTo("Connect Google Calendar to share your meetings");
    }

    @Test
    void anUnreachableCalendarOrClientListIsUnavailable() {
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com")));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.empty());
        when(calendar.agenda(any(), any(), any(), any())).thenThrow(new MeetingSourceException.Unavailable("Google Calendar could not be reached", null));
        assertThat(service.agenda("agent-1").calendar()).isEqualTo(ClientAgendaService.CalendarStatus.UNAVAILABLE);

        when(directory.myClients()).thenThrow(new MailboxException.DirectoryUnavailable("down", null));
        assertThat(service.agenda("agent-1").calendar()).isEqualTo(ClientAgendaService.CalendarStatus.UNAVAILABLE);
    }

    @Test
    void aMeetingSaysWhetherItIsOnGoogleMeetAndShowsTheNotetakerSentForThatClientButNeverTheLink() {
        when(notetaker.isEnabled()).thenReturn(true);
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com"),
            new ClientContact("c-2", "Kenji Watanabe", "kenji@example.com")));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
        when(calendar.agenda(any(), any(), any(), any())).thenReturn(List.of(
            new AgendaEvent("meet", "Portfolio review", NOW.plusSeconds(600), NOW.plusSeconds(3300), Set.of("amelia@example.com",
                "kenji@example.com"), "https://meet.google.com/abc-defg-hij"),
            event("room", NOW.plusSeconds(7200), NOW.plusSeconds(9000), "kenji@example.com")));
        when(notetakers.findByAgentIdAndEventIdIn("agent-1", Set.of("meet", "room")))
            .thenReturn(List.of(new MeetingNotetaker("agent-1", "meet", "c-1", "42", NOW)));

        ClientAgendaService.Agenda agenda = service.agenda("agent-1");

        assertThat(agenda.notetaker()).isTrue();
        assertThat(agenda.upcoming()).extracting(m -> m.eventId() + "/" + m.clientId() + "/" + m.googleMeet() + "/"
            + (m.notetaker() == null ? "-" : m.notetaker().status())).containsExactly("meet/c-1/true/JOINING", "meet/c-2/true/-",
            "room/c-2/false/-");
        assertThat(ClientAgendaService.Meeting.class.getRecordComponents()).extracting(c -> c.getName()).doesNotContain("meetUrl");
    }

    @Test
    void aNotetakerThatDroppedOutOfAMeetingStillGoingOnCarriesANoteToUploadTheTranscript() {
        when(notetaker.isEnabled()).thenReturn(true);
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com")));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
        when(calendar.agenda(any(), any(), any(), any())).thenReturn(List.of(new AgendaEvent("meet", "Portfolio review",
            NOW.minusSeconds(1200), NOW.plusSeconds(1800), Set.of("amelia@example.com"), "https://meet.google.com/abc-defg-hij")));
        MeetingNotetaker bot = new MeetingNotetaker("agent-1", "meet", "c-1", "42", NOW.minusSeconds(1200));
        // Got into the call, then its host died and the notetaker, back again, said the bot's meeting was over.
        ReflectionTestUtils.setField(bot, "status", MeetingNotetaker.Status.ENDED);
        ReflectionTestUtils.setField(bot, "joinedAt", NOW.minusSeconds(1100));
        ReflectionTestUtils.setField(bot, "endedAt", NOW.minusSeconds(60));
        ReflectionTestUtils.setField(bot, "seenAt", NOW.minusSeconds(60));
        when(notetakers.findByAgentIdAndEventIdIn("agent-1", Set.of("meet"))).thenReturn(List.of(bot));

        ClientAgendaService.Meeting meeting = service.agenda("agent-1").upcoming().getFirst();

        assertThat(meeting.notetaker().status()).isEqualTo(MeetingNotetaker.Status.ENDED);
        assertThat(meeting.notetaker().note()).startsWith("The notetaker left the call").contains("upload its transcript");
    }

    @Test
    void theNotetakerSwitchedOffIsNotLookedUp() {
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com")));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
        when(calendar.agenda(any(), any(), any(), any())).thenReturn(List.of(event("room", NOW.plusSeconds(600), NOW.plusSeconds(900),
            "amelia@example.com")));

        assertThat(service.agenda("agent-1").notetaker()).isFalse();
        verifyNoInteractions(notetakers);
    }

    @Test
    void aMeetingIsJoinableWithItsMeetLinkUntilItEnds() {
        when(directory.myClients()).thenReturn(List.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com"),
            new ClientContact("c-2", "Kenji Watanabe", "kenji@example.com")));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
        when(calendar.agenda(eq("token"), any(), eq(NOW.minus(ClientAgendaService.BEHIND)), eq(NOW.plus(ClientAgendaService.AHEAD))))
            .thenReturn(List.of(
                new AgendaEvent("family", "Family review", NOW.minusSeconds(600), NOW.plusSeconds(1800),
                    Set.of("amelia@example.com", "kenji@example.com"), "https://meet.google.com/abc-defg-hij"),
                new AgendaEvent("ended", "Catch-up", NOW.minusSeconds(3600), NOW.minusSeconds(60), Set.of("amelia@example.com"),
                    "https://meet.google.com/klm-nopq-rst")));

        ClientAgendaService.Joinable family = service.joinable("agent-1", "family", "c-1").orElseThrow();
        assertThat(family.meetUrl()).isEqualTo("https://meet.google.com/abc-defg-hij");
        assertThat(family.clients()).isEqualTo(2);
        assertThat(family.meeting().clientName()).isEqualTo("Amelia Tan");

        assertThat(service.joinable("agent-1", "ended", "c-1")).isEmpty();
        assertThat(service.joinable("agent-1", "family", "c-9")).isEmpty();
        assertThat(service.joinable("agent-1", "unknown", "c-1")).isEmpty();
    }

    static AgendaEvent event(String id, Instant start, Instant end, String... clients) {
        return new AgendaEvent(id, "Meeting " + id, start, end, Set.of(clients));
    }
}
