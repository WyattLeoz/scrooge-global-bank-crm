package com.scrooge.crm.clientrequest.domain.meetings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.CaseLockedException;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.CalendarEvent;
import com.scrooge.crm.clientrequest.domain.notetaker.MeetingNotetaker;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.Line;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MeetingNoteServiceTest {

    static final Instant NOW = Instant.parse("2026-10-10T04:00:00Z");
    static final String CLIENT = "jane.tan@example.com";
    static final String CLIENT_ID = "6f1c2a7e-4b9d-4c1e-9a55-2f0d8e7b3c10";
    static final UUID CASE_ID = UUID.randomUUID();
    static final UUID HEARD_ID = UUID.randomUUID();
    static final Instant SENT = Instant.parse("2026-10-08T01:58:00Z");
    static final CalendarEvent CARD_CALL = new CalendarEvent("evt-1", "Card call", Instant.parse("2026-10-08T02:00:00Z"),
        Instant.parse("2026-10-08T02:30:00Z"));

    final CaseService cases = mock(CaseService.class);
    final ClientDirectoryPort directory = mock(ClientDirectoryPort.class);
    final MeetingSourceService sources = mock(MeetingSourceService.class);
    final CalendarPort calendar = mock(CalendarPort.class);
    final NotetakerService notetakers = mock(NotetakerService.class);
    final MeetingFactExtractor extractor = mock(MeetingFactExtractor.class);
    final MeetingNoteStore store = mock(MeetingNoteStore.class);
    final CaseMeetingNoteRepository notes = mock(CaseMeetingNoteRepository.class);
    final RequestCase requestCase = mock(RequestCase.class);
    final MeetingNotetaker heard = mock(MeetingNotetaker.class);
    final MeetingNoteService service = new MeetingNoteService(cases, directory, sources, calendar, notetakers, extractor, store, notes,
        Clock.fixed(NOW, ZoneOffset.UTC));

    MeetingNoteServiceTest() {
        when(requestCase.id()).thenReturn(CASE_ID);
        when(requestCase.caseNumber()).thenReturn("CASE-2026-1");
        when(cases.isAssignedTo(requestCase, "agent-1")).thenReturn(true);
        when(requestCase.status()).thenReturn(CaseStatus.IN_REVIEW);
        when(requestCase.clientEmail()).thenReturn(CLIENT);
        when(requestCase.clientRef()).thenReturn(CLIENT_ID);
        when(requestCase.category()).thenReturn(RequestCategory.TRANSACTION_DISPUTE);
        when(requestCase.createdAt()).thenReturn(Instant.parse("2026-10-01T00:00:00Z"));
        CaseDetail detail = new CaseDetail(new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false), List.of(), List.of(),
            List.of(), List.of(), List.of());
        when(cases.get("CASE-2026-1", "agent-1")).thenReturn(detail);
        when(cases.get("CASE-2026-1", "admin-1")).thenReturn(detail);
        when(cases.openCase("CASE-2026-1", "agent-1")).thenReturn(requestCase);
        when(notes.findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(CASE_ID)).thenReturn(List.of());
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
        when(notetakers.isEnabled()).thenReturn(true);
        when(heard.id()).thenReturn(HEARD_ID);
        when(heard.eventId()).thenReturn("evt-1");
        when(heard.clientId()).thenReturn(CLIENT_ID);
        when(heard.sentAt()).thenReturn(SENT);
    }

    private void heardSaying(String clientId, Line... lines) {
        when(heard.clientId()).thenReturn(clientId);
        List<String> speakers = List.of(lines).stream().map(Line::speaker).distinct().toList();
        when(notetakers.heard("agent-1", HEARD_ID)).thenReturn(new NotetakerService.Heard(heard, List.of(lines), speakers, "Jane Tan"));
    }

    @Test
    void lookingStoresNothingAndListsTheNotetakersMeetingsBesideTheCalendars() {
        when(calendar.events("token", CLIENT, Instant.parse("2026-09-01T00:00:00Z"), NOW.plus(MeetingNoteService.LOOK_AHEAD)))
            .thenReturn(List.of(CARD_CALL,
                new CalendarEvent("evt-2", "Earlier chat", Instant.parse("2026-10-02T02:00:00Z"), Instant.parse("2026-10-02T02:30:00Z")),
                new CalendarEvent("evt-3", "Follow-up", Instant.parse("2026-10-12T02:00:00Z"), Instant.parse("2026-10-12T02:30:00Z"))));
        when(notetakers.transcripts("agent-1", CLIENT_ID)).thenReturn(List.of(heard));

        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "agent-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.OK);
        assertThat(overview.candidates()).containsExactly(
            new MeetingNoteService.Candidate(HEARD_ID.toString(), "Card call", CARD_CALL.start(), 1800, true, false),
            new MeetingNoteService.Candidate(null, "Earlier chat", Instant.parse("2026-10-02T02:00:00Z"), 1800, false, false));
        assertThat(overview.nextMeeting().title()).isEqualTo("Follow-up");
        verify(notetakers).refresh("agent-1");
        verify(store, never()).add(any(), any(), any(), any(), any());
    }

    @Test
    void aCaseWithoutAnEmailIsMatchedByTheEmailOnTheClientsProfile() {
        when(requestCase.clientEmail()).thenReturn(null);
        when(directory.myClient(CLIENT_ID)).thenReturn(Optional.of(new ClientContact(CLIENT_ID, "Jane Tan", CLIENT)));
        when(calendar.events("token", CLIENT, Instant.parse("2026-09-01T00:00:00Z"), NOW.plus(MeetingNoteService.LOOK_AHEAD)))
            .thenReturn(List.of(CARD_CALL));

        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "agent-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.OK);
        assertThat(overview.candidates()).extracting(MeetingNoteService.Candidate::title).containsExactly("Card call");
    }

    @Test
    void whenClientManagementCannotAnswerTheLookupSaysSoAndWhenItShowsNoEmailItSaysThat() {
        when(requestCase.clientEmail()).thenReturn(null);
        when(directory.myClient(CLIENT_ID)).thenThrow(new MailboxException.DirectoryUnavailable("Client Management answered 503", null))
            .thenReturn(Optional.empty());

        assertThat(service.overview("CASE-2026-1", "agent-1", true).lookup()).isEqualTo(new MeetingNoteService.Lookup(
            MeetingNoteService.LookupStatus.UNAVAILABLE, "The client's email could not be read from Client Management. Try again shortly."));
        assertThat(service.overview("CASE-2026-1", "agent-1", true).lookup().status())
            .isEqualTo(MeetingNoteService.LookupStatus.NO_CLIENT_EMAIL);
        verify(calendar, never()).events(any(), any(), any(), any());
    }

    @Test
    void theNotetakersMeetingsStillShowWhenTheCalendarIsDown() {
        when(calendar.events(any(), any(), any(), any())).thenThrow(new MeetingSourceException.Unavailable("Google Calendar could not be reached", null));
        when(notetakers.transcripts("agent-1", CLIENT_ID)).thenReturn(List.of(heard));

        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "agent-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.PARTIAL);
        assertThat(overview.lookup().message()).isEqualTo("Google Calendar: Google Calendar could not be reached.");
        assertThat(overview.candidates()).singleElement().satisfies(c -> {
            assertThat(c.title()).isEqualTo(MeetingNoteService.UNTITLED);
            assertThat(c.startedAt()).isEqualTo(SENT);
            assertThat(c.hasTranscript()).isTrue();
        });
    }

    @Test
    void withTheNotetakerOffACalendarProblemLeavesNothingToShow() {
        when(notetakers.isEnabled()).thenReturn(false);
        when(calendar.events(any(), any(), any(), any())).thenThrow(new MeetingSourceException.NotConnected("Reconnect Gmail and allow Calendar access"));

        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "agent-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.UNAVAILABLE);
        assertThat(overview.lookup().message()).isEqualTo("Google Calendar: Reconnect Gmail and allow Calendar access.");
    }

    @Test
    void aMeetingTheNotetakerHeardBeforeTheLookBackIsNotListed() {
        when(heard.sentAt()).thenReturn(Instant.parse("2026-08-20T02:00:00Z"));
        when(notetakers.transcripts("agent-1", CLIENT_ID)).thenReturn(List.of(heard));

        assertThat(service.overview("CASE-2026-1", "agent-1", true).candidates()).isEmpty();
    }

    @Test
    void anAdministratorGetsStoredNotesOnlyAndNoLookup() {
        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "admin-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.READ_ONLY);
        verify(calendar, never()).events(any(), any(), any(), any());
        verify(notetakers, never()).transcripts(any(), any());
    }

    @Test
    void aClosedCaseHasNoLookup() {
        when(requestCase.status()).thenReturn(CaseStatus.COMPLETED);

        assertThat(service.overview("CASE-2026-1", "agent-1", true).lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.CASE_CLOSED);
    }

    @Test
    void aCaseWithoutAClientEmailSaysWhy() {
        when(requestCase.clientEmail()).thenReturn(null);
        when(requestCase.clientRef()).thenReturn("CLI-1001");

        assertThat(service.overview("CASE-2026-1", "agent-1", true).lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.NO_CLIENT_EMAIL);
    }

    @Test
    void withTheModelOffNothingIsReadOrStored() {
        when(extractor.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", HEARD_ID)).isInstanceOf(MeetingNoteException.ModelOff.class);
        verify(store, never()).add(any(), any(), any(), any(), any());
        verify(notetakers, never()).heard(any(), any());
    }

    @Test
    void addingAMeetingThatIsAlreadyOnTheCaseReturnsTheExistingNote() {
        CaseMeetingNote existing = mock(CaseMeetingNote.class);
        when(notes.findByCaseIdAndExternalMeetingIdAndRemovedAtIsNull(CASE_ID, HEARD_ID.toString())).thenReturn(Optional.of(existing));

        MeetingNoteService.Added added = service.add("CASE-2026-1", "agent-1", HEARD_ID);

        assertThat(added.created()).isFalse();
        verify(notetakers, never()).heard(any(), any());
    }

    @Test
    void aClosedCaseRefusesAdd() {
        when(cases.openCase("CASE-2026-1", "agent-1")).thenThrow(new CaseLockedException("CASE-2026-1", CaseStatus.COMPLETED));

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", HEARD_ID)).isInstanceOf(CaseLockedException.class);
    }

    @Test
    void aMeetingWithAnotherClientIsRefused() {
        when(extractor.isEnabled()).thenReturn(true);
        heardSaying("another-client", new Line("Jane Tan", 9, 12, "My card is with me."));

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", HEARD_ID)).isInstanceOf(MeetingNoteException.NotClientMeeting.class);
        verify(extractor, never()).extract(any(), any(), any(), any());
    }

    @Test
    void aMeetingWhereNoOneSpokeUnderTheClientsNameIsRefused() {
        when(extractor.isEnabled()).thenReturn(true);
        heardSaying(CLIENT_ID, new Line("Ryan Lim", 1, 4, "Thanks for joining."), new Line("Guest", 5, 9, "My card is with me."));

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", HEARD_ID)).isInstanceOf(MeetingNoteException.ClientNotHeard.class);
        verify(extractor, never()).extract(any(), any(), any(), any());
    }

    @Test
    void anUnreadableMeetingStoresNothing() {
        when(extractor.isEnabled()).thenReturn(true);
        heardSaying(CLIENT_ID, new Line("Jane", 9, 12, "My card is with me."));
        when(extractor.extract(any(), any(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", HEARD_ID)).isInstanceOf(MeetingNoteException.Unreadable.class);
        verify(store, never()).add(any(), any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aReadableMeetingIsStoredAsCheckedFactsUnderItsCalendarTitle() {
        MeetingFacts facts = new MeetingFacts("Card with client.", List.of(), List.of(), List.of(), List.of());
        CaseMeetingNote saved = mock(CaseMeetingNote.class);
        when(extractor.isEnabled()).thenReturn(true);
        when(extractor.modelId()).thenReturn("model-1");
        heardSaying(CLIENT_ID, new Line("Jane", 9.6, 12.0, " My card is with me. "), new Line("Ryan Lim", 1.0, 4.0, "Thanks for joining."),
            new Line("Jane", 13.0, 13.5, "  "), new Line("Ryan Lim", 280.0, 287.2, "Speak soon."));
        when(extractor.extract(any(), any(), any(), any())).thenReturn(Optional.of(facts));
        when(calendar.events("token", CLIENT, SENT.minus(Duration.ofDays(1)), SENT.plus(Duration.ofHours(1)))).thenReturn(List.of(CARD_CALL));
        when(store.add(any(), any(), any(), any(), any())).thenReturn(new MeetingNoteStore.Saved(saved, true));

        MeetingNoteService.Added added = service.add("CASE-2026-1", "agent-1", HEARD_ID);

        assertThat(added.created()).isTrue();
        ArgumentCaptor<List<Sentence>> sentences = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<MeetingFactChecks.Speakers> speakers = ArgumentCaptor.forClass(MeetingFactChecks.Speakers.class);
        verify(extractor).extract(eq(RequestCategory.TRANSACTION_DISPUTE), any(), sentences.capture(), speakers.capture());
        assertThat(sentences.getValue()).containsExactly(new Sentence("Ryan Lim", "Thanks for joining.", 1),
            new Sentence("Jane", "My card is with me.", 9), new Sentence("Ryan Lim", "Speak soon.", 280));
        assertThat(speakers.getValue().isClient("Jane")).isTrue();
        ArgumentCaptor<CaseMeetingNote.Meeting> meeting = ArgumentCaptor.forClass(CaseMeetingNote.Meeting.class);
        verify(store).add(eq("CASE-2026-1"), eq("agent-1"), meeting.capture(), eq(facts), eq("model-1"));
        assertThat(meeting.getValue()).isEqualTo(new CaseMeetingNote.Meeting(HEARD_ID.toString(), "evt-1", "Card call", CARD_CALL.start(), 288, null));
    }

    @Test
    void aMeetingTheCalendarCannotFindIsStillAddedUnderAPlainTitle() {
        when(extractor.isEnabled()).thenReturn(true);
        heardSaying(CLIENT_ID, new Line("Jane Tan", 9, 12, "My card is with me."));
        when(extractor.extract(any(), any(), any(), any())).thenReturn(Optional.of(new MeetingFacts("Card.", List.of(), List.of(), List.of(), List.of())));
        when(calendar.events(any(), any(), any(), any())).thenThrow(new MeetingSourceException.Unavailable("Google Calendar could not be reached", null));
        when(store.add(any(), any(), any(), any(), any())).thenReturn(new MeetingNoteStore.Saved(mock(CaseMeetingNote.class), true));

        service.add("CASE-2026-1", "agent-1", HEARD_ID);

        ArgumentCaptor<CaseMeetingNote.Meeting> meeting = ArgumentCaptor.forClass(CaseMeetingNote.Meeting.class);
        verify(store).add(any(), any(), meeting.capture(), any(), any());
        assertThat(meeting.getValue().title()).isEqualTo(MeetingNoteService.UNTITLED);
        assertThat(meeting.getValue().startedAt()).isEqualTo(SENT);
    }
}
