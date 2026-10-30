package com.scrooge.crm.clientrequest.domain.meetings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseLockedException;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseView;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.context.ClientRecordsPort;
import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.CalendarEvent;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Sentence;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Transcript;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.TranscriptSummary;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MeetingNoteServiceTest {

    static final Instant NOW = Instant.parse("2026-10-10T04:00:00Z");
    static final String CLIENT = "jane.tan@example.com";
    static final UUID CASE_ID = UUID.randomUUID();
    static final TranscriptSummary SUMMARY = new TranscriptSummary("t1", "Card call", Instant.parse("2026-10-08T02:00:00Z"), 300, "https://ff/t1", "evt-1");

    final CaseService cases = mock(CaseService.class);
    final ClientRecordsPort records = mock(ClientRecordsPort.class);
    final MeetingSourceService sources = mock(MeetingSourceService.class);
    final CalendarPort calendar = mock(CalendarPort.class);
    final TranscriptPort transcripts = mock(TranscriptPort.class);
    final MeetingFactExtractor extractor = mock(MeetingFactExtractor.class);
    final MeetingNoteStore store = mock(MeetingNoteStore.class);
    final CaseMeetingNoteRepository notes = mock(CaseMeetingNoteRepository.class);
    final RequestCase requestCase = mock(RequestCase.class);
    final MeetingNoteService service = new MeetingNoteService(cases, records, sources, calendar, transcripts, extractor, store, notes,
        Clock.fixed(NOW, ZoneOffset.UTC));

    MeetingNoteServiceTest() {
        when(requestCase.id()).thenReturn(CASE_ID);
        when(requestCase.caseNumber()).thenReturn("CASE-2026-1");
        when(cases.isAssignedTo(requestCase, "agent-1")).thenReturn(true);
        when(requestCase.status()).thenReturn(CaseStatus.IN_REVIEW);
        when(requestCase.clientEmail()).thenReturn(CLIENT);
        when(requestCase.category()).thenReturn(RequestCategory.TRANSACTION_DISPUTE);
        when(requestCase.createdAt()).thenReturn(Instant.parse("2026-10-01T00:00:00Z"));
        CaseDetail detail = new CaseDetail(new CaseView(requestCase, false, EnumSet.noneOf(CaseStatus.class), false), List.of(), List.of(),
            List.of(), List.of(), List.of());
        when(cases.get("CASE-2026-1", "agent-1")).thenReturn(detail);
        when(cases.get("CASE-2026-1", "admin-1")).thenReturn(detail);
        when(cases.openCase("CASE-2026-1", "agent-1")).thenReturn(requestCase);
        when(notes.findByCaseIdAndRemovedAtIsNullOrderByStartedAtDesc(CASE_ID)).thenReturn(List.of());
        when(sources.firefliesAccess("agent-1")).thenReturn(new MeetingSourceService.FirefliesAccess("key", "agent@example.com", "Ryan Lim"));
        when(sources.calendarAccessToken("agent-1")).thenReturn(Optional.of("token"));
    }

    private Transcript transcript(List<String> participants) {
        return new Transcript(SUMMARY, "agent@example.com", participants, List.of(new Sentence("Jane Tan", "My card is with me.", 9)));
    }

    @Test
    void lookingStoresNothingAndFindsPastAndNextMeetings() {
        when(calendar.events("token", CLIENT, Instant.parse("2026-09-01T00:00:00Z"), NOW.plus(MeetingNoteService.LOOK_AHEAD)))
            .thenReturn(List.of(new CalendarEvent("evt-1", "Card call", SUMMARY.startedAt(), SUMMARY.startedAt().plusSeconds(1800)),
                new CalendarEvent("evt-2", "Earlier chat", Instant.parse("2026-10-02T02:00:00Z"), Instant.parse("2026-10-02T02:30:00Z")),
                new CalendarEvent("evt-3", "Follow-up", Instant.parse("2026-10-12T02:00:00Z"), Instant.parse("2026-10-12T02:30:00Z"))));
        when(transcripts.transcripts("key", CLIENT, Instant.parse("2026-09-01T00:00:00Z"), NOW)).thenReturn(List.of(SUMMARY));

        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "agent-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.OK);
        assertThat(overview.candidates()).extracting(MeetingNoteService.Candidate::title).containsExactly("Card call", "Earlier chat");
        assertThat(overview.candidates().get(1).hasTranscript()).isFalse();
        assertThat(overview.nextMeeting().title()).isEqualTo("Follow-up");
        verify(store, never()).add(any(), any(), any(), any(), any());
    }

    @Test
    void oneSourceBeingDownStillShowsTheOther() {
        when(calendar.events(any(), any(), any(), any())).thenThrow(new MeetingSourceException.Unavailable("Google Calendar could not be reached", null));
        when(transcripts.transcripts(any(), any(), any(), any())).thenReturn(List.of(SUMMARY));

        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "agent-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.PARTIAL);
        assertThat(overview.lookup().message()).contains("Google Calendar");
        assertThat(overview.candidates()).hasSize(1);
    }

    @Test
    void eachSourceProblemIsAFullSentenceJoinedWithASpace() {
        when(calendar.events(any(), any(), any(), any())).thenThrow(new MeetingSourceException.NotConnected("Reconnect Gmail and allow Calendar access"));
        when(transcripts.transcripts(any(), any(), any(), any())).thenThrow(new MeetingSourceException.Unavailable("Fireflies is limiting requests. Try again in a minute.", null));

        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "agent-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.UNAVAILABLE);
        assertThat(overview.lookup().message()).isEqualTo(
            "Google Calendar: Reconnect Gmail and allow Calendar access. Fireflies: Fireflies is limiting requests. Try again in a minute.");
    }

    @Test
    void anAdministratorGetsStoredNotesOnlyAndNoLookup() {
        MeetingNoteService.Overview overview = service.overview("CASE-2026-1", "admin-1", true);

        assertThat(overview.lookup().status()).isEqualTo(MeetingNoteService.LookupStatus.READ_ONLY);
        verify(calendar, never()).events(any(), any(), any(), any());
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
    void withTheModelOffNothingIsStored() {
        when(extractor.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", "t1")).isInstanceOf(MeetingNoteException.ModelOff.class);
        verify(store, never()).add(any(), any(), any(), any(), any());
        verify(transcripts, never()).transcript(any(), any());
    }

    @Test
    void addingAMeetingThatIsAlreadyOnTheCaseReturnsTheExistingNote() {
        CaseMeetingNote existing = mock(CaseMeetingNote.class);
        when(notes.findByCaseIdAndExternalMeetingIdAndRemovedAtIsNull(CASE_ID, "t1")).thenReturn(Optional.of(existing));

        MeetingNoteService.Added added = service.add("CASE-2026-1", "agent-1", "t1");

        assertThat(added.created()).isFalse();
        verify(transcripts, never()).transcript(any(), any());
    }

    @Test
    void aClosedCaseRefusesAdd() {
        when(cases.openCase("CASE-2026-1", "agent-1")).thenThrow(new CaseLockedException("CASE-2026-1", CaseStatus.COMPLETED));

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", "t1")).isInstanceOf(CaseLockedException.class);
    }

    @Test
    void aMeetingWithoutTheClientIsRefused() {
        when(extractor.isEnabled()).thenReturn(true);
        when(transcripts.transcript("key", "t1")).thenReturn(transcript(List.of("someone.else@example.com")));

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", "t1")).isInstanceOf(MeetingNoteException.NotClientMeeting.class);
        verify(extractor, never()).extract(any(), any(), any(), any());
    }

    @Test
    void anUnreadableMeetingStoresNothing() {
        when(extractor.isEnabled()).thenReturn(true);
        when(transcripts.transcript("key", "t1")).thenReturn(transcript(List.of(CLIENT)));
        when(extractor.extract(any(), any(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.add("CASE-2026-1", "agent-1", "t1")).isInstanceOf(MeetingNoteException.Unreadable.class);
        verify(store, never()).add(any(), any(), any(), any(), any());
    }

    @Test
    void aReadableMeetingIsStoredAsCheckedFacts() {
        MeetingFacts facts = new MeetingFacts("Card with client.", List.of(), List.of(), List.of(), List.of());
        CaseMeetingNote saved = mock(CaseMeetingNote.class);
        when(extractor.isEnabled()).thenReturn(true);
        when(extractor.modelId()).thenReturn("model-1");
        when(transcripts.transcript("key", "t1")).thenReturn(transcript(List.of(CLIENT)));
        when(extractor.extract(any(), any(), any(), any())).thenReturn(Optional.of(facts));
        when(store.add(any(), any(), any(), any(), any())).thenReturn(new MeetingNoteStore.Saved(saved, true));

        MeetingNoteService.Added added = service.add("CASE-2026-1", "agent-1", "t1");

        assertThat(added.created()).isTrue();
        verify(store).add(any(), any(), any(), any(), any());
    }
}