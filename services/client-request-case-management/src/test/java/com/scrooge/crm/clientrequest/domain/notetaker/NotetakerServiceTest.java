package com.scrooge.crm.clientrequest.domain.notetaker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.CaseAccessDeniedException;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.memory.ClientAgendaService;
import com.scrooge.crm.clientrequest.domain.memory.ClientAgendaService.Joinable;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.BotStatus;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.Line;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

class NotetakerServiceTest {

    static final Instant NOW = Instant.parse("2026-11-03T01:50:00Z");
    static final Instant STARTS = NOW.plus(Duration.ofMinutes(10));
    static final String MEET = "https://meet.google.com/abc-defg-hij";

    final NotetakerPort notetaker = mock(NotetakerPort.class);
    final MeetingNotetakerRepository notetakers = mock(MeetingNotetakerRepository.class);
    final ClientAgendaService agenda = mock(ClientAgendaService.class);
    final ClientDirectoryPort directory = mock(ClientDirectoryPort.class);
    final AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
    final NotetakerService service = new NotetakerService(notetaker, notetakers, agenda, directory, audits,
        TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void enabled() {
        when(notetaker.isEnabled()).thenReturn(true);
        when(notetakers.saveAndFlush(any())).then(returnsFirstArg());
    }

    @Test
    void aBotIsSentOnceTheAgentConfirmsTheClientAgreedAndWhoConfirmedAndWhenIsAudited() {
        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(MEET, 1, STARTS)));
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-1")).thenReturn(Optional.empty());
        when(notetaker.send(MEET)).thenReturn("42");

        NotetakerView view = service.send("agent-1", "evt-1", "c-1", true);

        assertThat(view.status()).isEqualTo(MeetingNotetaker.Status.JOINING);
        assertThat(view.transcript()).isFalse();
        ArgumentCaptor<MeetingNotetaker> saved = ArgumentCaptor.forClass(MeetingNotetaker.class);
        verify(notetakers).saveAndFlush(saved.capture());
        assertThat(saved.getValue().botId()).isEqualTo("42");
        assertThat(saved.getValue().clientId()).isEqualTo("c-1");
        assertThat(saved.getValue().consentConfirmedBy()).isEqualTo("agent-1");
        assertThat(saved.getValue().consentConfirmedAt()).isEqualTo(NOW);
        AuditOutbox audit = audited();
        assertThat(audit.action()).isEqualTo("CASE_CLIENT_MEMORY_NOTETAKER_SENT");
        assertThat(audit.actorId()).isEqualTo("agent-1");
        assertThat(audit.clientId()).isEqualTo("c-1");
        assertThat(audit.occurredAt()).isEqualTo(NOW);
    }

    @Test
    void nothingIsSentUntilTheAgentConfirmsTheClientAgreed() {
        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", false)).isInstanceOf(CaseValidationException.class);

        verifyNoInteractions(agenda, audits);
        verify(notetaker, never()).send(anyString());
    }

    @Test
    void onlyAGoogleMeetCallWithOneClientFromFifteenMinutesBeforeItStarts() {
        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", true))
            .isInstanceOf(NotetakerException.NotOffered.class).hasMessageContaining("not coming up");

        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(null, 1, STARTS)));
        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", true))
            .isInstanceOf(NotetakerException.NotOffered.class).hasMessageContaining("no Meet link");

        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(MEET, 2, STARTS)));
        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", true))
            .isInstanceOf(NotetakerException.NotOffered.class).hasMessageContaining("this one has 2");

        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(MEET, 1, NOW.plus(Duration.ofMinutes(16)))));
        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", true))
            .isInstanceOf(NotetakerException.NotOffered.class).hasMessageContaining("15 minutes before");

        verify(notetaker, never()).send(anyString());
        verifyNoInteractions(audits);

        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(MEET, 1, NOW.plus(NotetakerService.JOINS_FROM))));
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-1")).thenReturn(Optional.empty());
        when(notetaker.send(MEET)).thenReturn("42");
        assertThat(service.send("agent-1", "evt-1", "c-1", true).status()).isEqualTo(MeetingNotetaker.Status.JOINING);
    }

    @Test
    void aBotAlreadyInTheCallOrDoneIsNotSentTwice() {
        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(MEET, 1, STARTS)));
        MeetingNotetaker row = row("41", BotStatus.IN_CALL);
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-1")).thenReturn(Optional.of(row));

        assertThat(service.send("agent-1", "evt-1", "c-1", true).status()).isEqualTo(MeetingNotetaker.Status.IN_CALL);
        row.seen(BotStatus.ENDED, NOW);
        assertThat(service.send("agent-1", "evt-1", "c-1", true).transcript()).isTrue();

        verify(notetaker, never()).send(anyString());
        verifyNoInteractions(audits);
    }

    @Test
    void aBotThatFailedIsDeletedAndSentAgainWithConsentConfirmedAgain() {
        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(MEET, 1, STARTS)));
        MeetingNotetaker row = row("41", BotStatus.FAILED);
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-1")).thenReturn(Optional.of(row));
        when(notetakers.findById(row.id())).thenReturn(Optional.of(row));
        when(notetaker.purge("41")).thenReturn(false);

        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", true)).isInstanceOf(NotetakerException.Busy.class);
        verify(notetaker, never()).send(anyString());

        when(notetaker.purge("41")).thenReturn(true);
        when(notetaker.send(MEET)).thenReturn("42");
        NotetakerView view = service.send("agent-1", "evt-1", "c-1", true);

        assertThat(view.status()).isEqualTo(MeetingNotetaker.Status.JOINING);
        assertThat(row.botId()).isEqualTo("42");
        assertThat(row.purgedAt()).isNull();
        assertThat(row.endedAt()).isNull();
        assertThat(row.consentConfirmedAt()).isEqualTo(NOW);
        assertThat(allAudited()).extracting(a -> a.action() + "/" + a.actorId() + "/" + a.reasonCode()).containsExactly(
            "CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED/system/NOTETAKER_SENT_AGAIN",
            "CASE_CLIENT_MEMORY_NOTETAKER_SENT/agent-1/null");
    }

    @Test
    void aBotThatCannotBeRecordedIsTakenBackOutOfTheCall() {
        when(agenda.joinable("agent-1", "evt-1", "c-1")).thenReturn(Optional.of(joinable(MEET, 1, STARTS)));
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-1")).thenReturn(Optional.empty());
        when(notetaker.send(MEET)).thenReturn("42");
        when(notetakers.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uq_client_meeting_notetaker"));

        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", true)).isInstanceOf(DataIntegrityViolationException.class);

        verify(notetaker).stop("42");
    }

    @Test
    void theNotetakerSwitchedOffIsNeverAskedAnything() {
        when(notetaker.isEnabled()).thenReturn(false);
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.send("agent-1", "evt-1", "c-1", true)).isInstanceOf(NotetakerException.Off.class);
        assertThatThrownBy(() -> service.stop("agent-1", id)).isInstanceOf(NotetakerException.Off.class);
        assertThatThrownBy(() -> service.transcript("agent-1", id)).isInstanceOf(NotetakerException.Off.class);
        service.refresh("agent-1");
        service.release("agent-1", "evt-1");
        assertThat(service.purgeDue()).isZero();

        verifyNoInteractions(agenda, notetakers, audits);
    }

    @Test
    void theAgentTakesTheBotOutAndThatIsAudited() {
        MeetingNotetaker row = row("41", BotStatus.IN_CALL);
        when(notetakers.findByIdAndAgentId(row.id(), "agent-1")).thenReturn(Optional.of(row));

        service.stop("agent-1", row.id());
        service.stop("agent-1", row.id());

        verify(notetaker, times(1)).stop("41");
        assertThat(row.status()).isEqualTo(MeetingNotetaker.Status.STOPPED);
        assertThat(row.endedAt()).isEqualTo(NOW);
        AuditOutbox audit = audited();
        assertThat(audit.action()).isEqualTo("CASE_CLIENT_MEMORY_NOTETAKER_STOPPED");
        assertThat(audit.actorId()).isEqualTo("agent-1");

        when(notetakers.findByIdAndAgentId(row.id(), "agent-2")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.stop("agent-2", row.id())).isInstanceOf(NotetakerException.NotFound.class);
    }

    @Test
    void aStoppedBotStaysStoppedWhateverTheNotetakerSays() {
        MeetingNotetaker row = row("41", BotStatus.IN_CALL);
        row.stopped(NOW);
        row.seen(BotStatus.ENDED, NOW.plusSeconds(60));

        assertThat(row.status()).isEqualTo(MeetingNotetaker.Status.STOPPED);
        assertThat(row.transcriptReady()).isFalse();
    }

    @Test
    void readingTheMeetingsAsksAboutLiveBotsUntilTheNotetakerCannotBeReached() {
        MeetingNotetaker first = row("41", BotStatus.JOINING);
        MeetingNotetaker second = row("42", BotStatus.JOINING);
        when(notetakers.findByAgentIdAndStatusInAndSentAtAfterOrderBySentAtDesc("agent-1", MeetingNotetaker.Status.LIVE,
            NOW.minus(Duration.ofDays(1)), Limit.of(NotetakerService.REFRESH_AT_MOST))).thenReturn(List.of(first, second));
        when(notetaker.status("41")).thenReturn(BotStatus.WAITING);
        when(notetaker.status("42")).thenThrow(new NotetakerException.Unavailable(null));

        service.refresh("agent-1");

        assertThat(first.status()).isEqualTo(MeetingNotetaker.Status.WAITING);
        assertThat(second.status()).isEqualTo(MeetingNotetaker.Status.JOINING);
        verify(notetakers).save(first);
        verify(notetakers, never()).save(second);
    }

    @Test
    void aBotThatDropsOutOfTheCallBeforeTheMeetingEndsSaysToUploadTheTranscriptInstead() {
        Instant meetingEnds = NOW.plus(Duration.ofMinutes(30));
        MeetingNotetaker row = row("41", BotStatus.IN_CALL);
        assertThat(row.joinedAt()).isEqualTo(NOW);
        assertThat(NotetakerView.of(row, meetingEnds, NOW).note()).isNull();

        // The host died: the notetaker answers again only once it is back, and says the bot's meeting is over.
        assertThat(NotetakerView.of(row, meetingEnds, NOW.plusSeconds(30)).note()).isNull();
        assertThat(NotetakerView.of(row, meetingEnds, NOW.plus(Duration.ofMinutes(2))).note()).isEqualTo(NotetakerView.UNREACHED);
        row.seen(BotStatus.ENDED, NOW.plus(Duration.ofMinutes(12)));

        NotetakerView view = NotetakerView.of(row, meetingEnds, NOW.plus(Duration.ofMinutes(12)));
        assertThat(view.note()).isEqualTo(NotetakerView.LEFT).contains("upload its transcript");
        assertThat(view.transcript()).isTrue();
    }

    @Test
    void aBotThatFailsAfterGettingInHasDroppedOutButOneThatNeverGotInHasNot() {
        Instant meetingEnds = NOW.plus(Duration.ofMinutes(30));
        MeetingNotetaker dropped = row("41", BotStatus.IN_CALL);
        dropped.seen(BotStatus.FAILED, NOW.plusSeconds(60));
        assertThat(NotetakerView.of(dropped, meetingEnds, NOW.plusSeconds(60)).note()).isEqualTo(NotetakerView.LEFT);

        MeetingNotetaker neverIn = row("42", BotStatus.FAILED);
        assertThat(neverIn.joinedAt()).isNull();
        assertThat(NotetakerView.of(neverIn, meetingEnds, NOW).note()).isNull();
    }

    @Test
    void aBotThatLeftAtTheEndOrWasTakenOutByTheAgentHasNotDroppedOut() {
        Instant meetingEnds = NOW.plus(Duration.ofMinutes(3));
        MeetingNotetaker atTheEnd = row("41", BotStatus.IN_CALL);
        atTheEnd.seen(BotStatus.ENDED, NOW.plusSeconds(60));
        assertThat(NotetakerView.of(atTheEnd, meetingEnds, NOW.plusSeconds(60)).note()).isNull();

        MeetingNotetaker takenOut = row("42", BotStatus.IN_CALL);
        takenOut.stopped(NOW);
        assertThat(NotetakerView.of(takenOut, NOW.plus(Duration.ofMinutes(30)), NOW.plus(Duration.ofMinutes(5))).note()).isNull();

        MeetingNotetaker overrunning = row("43", BotStatus.IN_CALL);
        assertThat(NotetakerView.of(overrunning, NOW.minusSeconds(60), NOW.plus(Duration.ofMinutes(5))).note()).isNull();
    }

    @Test
    void readingTheMeetingsRecordsWhenTheBotGotInAndWhenTheNotetakerLastAnswered() {
        MeetingNotetaker row = row("41", BotStatus.WAITING);
        when(notetakers.findByAgentIdAndStatusInAndSentAtAfterOrderBySentAtDesc("agent-1", MeetingNotetaker.Status.LIVE,
            NOW.minus(Duration.ofDays(1)), Limit.of(NotetakerService.REFRESH_AT_MOST))).thenReturn(List.of(row));
        when(notetaker.status("41")).thenReturn(BotStatus.IN_CALL);

        service.refresh("agent-1");

        assertThat(row.joinedAt()).isEqualTo(NOW);
        assertThat(row.seenAt()).isEqualTo(NOW);
    }

    @Test
    void aBotSentAgainStartsAgainWithoutHavingGotIn() {
        MeetingNotetaker row = row("41", BotStatus.IN_CALL);
        row.seen(BotStatus.FAILED, NOW);

        row.sent("c-1", "42", NOW.plusSeconds(60));

        assertThat(row.joinedAt()).isNull();
        assertThat(row.seenAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void theTranscriptOfAMeetingThatEndedIsWebVttWithTheAgentPickedOutWhenClear() {
        MeetingNotetaker row = row("41", BotStatus.IN_CALL);
        when(notetakers.findByIdAndAgentId(row.id(), "agent-1")).thenReturn(Optional.of(row));
        when(notetaker.status("41")).thenReturn(BotStatus.ENDED);
        when(directory.myClient("c-1")).thenReturn(Optional.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com")));
        when(notetaker.transcript("41")).thenReturn(List.of(
            new Line("Amelia", 4.0, 7.5, "My son starts NS in January."),
            new Line("Wei Ming Lim", 0.5, 3.0, "Thanks for making time, Amelia.")));

        NotetakerService.Transcript transcript = service.transcript("agent-1", row.id());

        assertThat(transcript.clientId()).isEqualTo("c-1");
        assertThat(transcript.speakers()).containsExactly("Wei Ming Lim", "Amelia");
        assertThat(transcript.agentSpeaker()).isEqualTo("Wei Ming Lim");
        assertThat(transcript.text()).startsWith("WEBVTT\n").contains("<v Amelia>My son starts NS in January.");
        assertThat(row.status()).isEqualTo(MeetingNotetaker.Status.ENDED);
        assertThat(row.endedAt()).isEqualTo(NOW);
        AuditOutbox audit = audited();
        assertThat(audit.action()).isEqualTo("CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_READ");
        assertThat(audit.clientId()).isEqualTo("c-1");
        assertThat(audit.actorId()).isEqualTo("agent-1");
        assertThat(audit.caseId()).isNull();
        assertThat(audit.reasonCode()).isNull();
    }

    @Test
    void noTranscriptWhileTheBotIsInTheCallOrOnceItIsStoppedOrDeleted() {
        MeetingNotetaker live = row("41", BotStatus.IN_CALL);
        when(notetakers.findByIdAndAgentId(live.id(), "agent-1")).thenReturn(Optional.of(live));
        when(notetaker.status("41")).thenReturn(BotStatus.IN_CALL);
        assertThatThrownBy(() -> service.transcript("agent-1", live.id()))
            .isInstanceOf(NotetakerException.NoTranscript.class).hasMessageContaining("once the notetaker has left");

        MeetingNotetaker stopped = row("42", BotStatus.IN_CALL);
        stopped.stopped(NOW);
        when(notetakers.findByIdAndAgentId(stopped.id(), "agent-1")).thenReturn(Optional.of(stopped));
        assertThatThrownBy(() -> service.transcript("agent-1", stopped.id())).isInstanceOf(NotetakerException.NoTranscript.class);

        MeetingNotetaker deleted = row("43", BotStatus.ENDED);
        deleted.purged(NOW);
        when(notetakers.findByIdAndAgentId(deleted.id(), "agent-1")).thenReturn(Optional.of(deleted));
        assertThatThrownBy(() -> service.transcript("agent-1", deleted.id()))
            .isInstanceOf(NotetakerException.NoTranscript.class).hasMessageContaining("deleted");

        verify(notetaker, never()).transcript(anyString());
        verifyNoInteractions(audits);
    }

    @Test
    void aClientNoLongerTheAgentsOrASilentMeetingGivesNoTranscript() {
        MeetingNotetaker row = row("41", BotStatus.ENDED);
        when(notetakers.findByIdAndAgentId(row.id(), "agent-1")).thenReturn(Optional.of(row));
        when(directory.myClient("c-1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.transcript("agent-1", row.id())).isInstanceOf(CaseAccessDeniedException.class);
        verify(notetaker, never()).transcript(anyString());

        when(directory.myClient("c-1")).thenReturn(Optional.of(new ClientContact("c-1", "Amelia Tan", "amelia@example.com")));
        when(notetaker.transcript("41")).thenReturn(List.of(new Line("Amelia", 0, 1, "  ")));
        assertThatThrownBy(() -> service.transcript("agent-1", row.id()))
            .isInstanceOf(NotetakerException.NoTranscript.class).hasMessageContaining("heard nothing");
        verifyNoInteractions(audits);
    }

    @Test
    void aCaseListsTheAgentsEndedMeetingsWithTheClientOnlyWhileTheNotetakerIsOn() {
        MeetingNotetaker ended = row("41", BotStatus.ENDED);
        when(notetakers.findByAgentIdAndClientIdAndStatusAndPurgedAtIsNullOrderBySentAtDesc("agent-1", "c-1", MeetingNotetaker.Status.ENDED))
            .thenReturn(List.of(ended));

        assertThat(service.transcripts("agent-1", "c-1")).containsExactly(ended);
        assertThat(service.transcripts("agent-1", null)).isEmpty();

        when(notetaker.isEnabled()).thenReturn(false);
        assertThat(service.transcripts("agent-1", "c-1")).isEmpty();
    }

    @Test
    void answeringTheDebriefPromptDeletesTheTranscriptOfAMeetingThatEnded() {
        MeetingNotetaker ended = row("41", BotStatus.ENDED);
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-1")).thenReturn(Optional.of(ended));
        when(notetaker.purge("41")).thenReturn(true);

        service.release("agent-1", "evt-1");

        assertThat(ended.purgedAt()).isEqualTo(NOW);
        assertThat(ended.deleteRequestedAt()).isEqualTo(NOW);
        // Once when its deletion is asked for, once when it is deleted.
        verify(notetakers, times(2)).save(ended);
        AuditOutbox audit = audited();
        assertThat(audit.action()).isEqualTo("CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED");
        assertThat(audit.actorId()).isEqualTo("system");
        assertThat(audit.clientId()).isEqualTo("c-1");
        assertThat(audit.reasonCode()).isEqualTo("DEBRIEF_ANSWERED");
        assertThat(audit.occurredAt()).isEqualTo(NOW);

        MeetingNotetaker live = row("42", BotStatus.IN_CALL);
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-2")).thenReturn(Optional.of(live));
        service.release("agent-1", "evt-2");
        verify(notetaker, never()).purge("42");
    }

    @Test
    void aDebriefDeletionTheNotetakerHasNotConfirmedHidesTheTranscriptAndTheSweepFinishesIt() {
        MeetingNotetaker ended = row("41", BotStatus.ENDED);
        when(notetakers.findByAgentIdAndEventId("agent-1", "evt-41")).thenReturn(Optional.of(ended));
        when(notetakers.findByIdAndAgentId(ended.id(), "agent-1")).thenReturn(Optional.of(ended));
        when(notetaker.purge("41")).thenReturn(false);

        service.release("agent-1", "evt-41");

        // Not deleted, but no longer offered: not ready, not listed on a case, not readable.
        assertThat(ended.purgedAt()).isNull();
        assertThat(ended.deleteRequestedAt()).isEqualTo(NOW);
        assertThat(ended.transcriptReady()).isFalse();
        verify(notetakers).save(ended);
        when(notetakers.findByAgentIdAndClientIdAndStatusAndPurgedAtIsNullOrderBySentAtDesc("agent-1", "c-1", MeetingNotetaker.Status.ENDED))
            .thenReturn(List.of(ended));
        assertThat(service.transcripts("agent-1", "c-1")).isEmpty();
        assertThatThrownBy(() -> service.transcript("agent-1", ended.id()))
            .isInstanceOf(NotetakerException.NoTranscript.class).hasMessageContaining("deleted");
        verifyNoInteractions(audits);

        // The sweep takes it before its 48 hours are up, and audits why it was deleted.
        when(notetakers.findToPurge(any(), any())).thenReturn(List.of(ended));
        when(notetaker.purge("41")).thenReturn(true);
        assertThat(service.purgeDue()).isEqualTo(1);
        assertThat(ended.purgedAt()).isEqualTo(NOW);
        assertThat(ended.deleteRequestedAt()).isEqualTo(NOW);
        assertThat(audited().reasonCode()).isEqualTo("DEBRIEF_ANSWERED");
    }

    @Test
    void theSweepTakesOutBotsStillInACallAndDeletesTranscriptsThatAreDue() {
        MeetingNotetaker lingering = row("41", BotStatus.IN_CALL);
        MeetingNotetaker ended = row("42", BotStatus.ENDED);
        MeetingNotetaker leaving = row("43", BotStatus.ENDED);
        when(notetakers.findToPurge(NOW.minus(Duration.ofHours(48)), Limit.of(NotetakerService.PURGE_AT_MOST)))
            .thenReturn(List.of(lingering, ended, leaving));
        when(notetaker.status("41")).thenReturn(BotStatus.IN_CALL);
        when(notetaker.purge("41")).thenReturn(false);
        when(notetaker.purge("42")).thenReturn(true);
        when(notetaker.purge("43")).thenThrow(new NotetakerException.Unavailable(null));

        assertThat(service.purgeDue()).isEqualTo(1);

        verify(notetaker).stop("41");
        assertThat(lingering.purgedAt()).isNull();
        assertThat(ended.purgedAt()).isEqualTo(NOW);
        assertThat(leaving.purgedAt()).isNull();
        // Only the one deleted is audited, by the system.
        assertThat(audited().reasonCode()).isEqualTo("KEPT_48_HOURS");
        assertThat(audited().actorId()).isEqualTo("system");
    }

    @Test
    void aBotTheAgentTookOutIsDeletedByTheSweepAndAuditedAsStopped() {
        MeetingNotetaker stopped = row("44", BotStatus.IN_CALL);
        stopped.stopped(NOW);
        when(notetakers.findToPurge(any(), any())).thenReturn(List.of(stopped));
        when(notetaker.purge("44")).thenReturn(true);

        assertThat(service.purgeDue()).isEqualTo(1);

        assertThat(audited().reasonCode()).isEqualTo("NOTETAKER_STOPPED");
    }

    @Test
    void theSweepStopsWhenTheNotetakerCannotBeReached() {
        MeetingNotetaker lingering = row("41", BotStatus.IN_CALL);
        MeetingNotetaker ended = row("42", BotStatus.ENDED);
        when(notetakers.findToPurge(any(), any())).thenReturn(List.of(lingering, ended));
        when(notetaker.status("41")).thenThrow(new NotetakerException.Unavailable(null));

        assertThat(service.purgeDue()).isZero();

        verify(notetaker, never()).purge(anyString());
        verifyNoInteractions(audits);
    }

    private List<AuditOutbox> allAudited() {
        ArgumentCaptor<AuditOutbox> audit = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(audits, times(2)).save(audit.capture());
        return audit.getAllValues();
    }

    private AuditOutbox audited() {
        ArgumentCaptor<AuditOutbox> audit = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(audits).save(audit.capture());
        return audit.getValue();
    }

    static Joinable joinable(String meetUrl, int clients, Instant startsAt) {
        return new Joinable(new ClientAgendaService.Meeting("evt-1", "Portfolio review", startsAt, startsAt.plus(Duration.ofMinutes(45)),
            "c-1", "Amelia Tan", meetUrl != null, null), meetUrl, clients);
    }

    static MeetingNotetaker row(String botId, BotStatus status) {
        MeetingNotetaker row = new MeetingNotetaker("agent-1", "evt-" + botId, "c-1", botId, NOW.minus(Duration.ofMinutes(30)));
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        if (status != BotStatus.JOINING) {
            row.seen(status, NOW);
        }
        return row;
    }
}
