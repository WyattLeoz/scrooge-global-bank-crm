package com.scrooge.crm.clientrequest.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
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
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import com.scrooge.crm.clientrequest.domain.memory.ClientMemoryService.Source;
import com.scrooge.crm.clientrequest.infrastructure.classification.MeteredBedrock;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ClientMemoryServiceTest {

    /** 31 Oct 2026 in Singapore, though still the 30th in UTC. */
    private static final Instant NOW = Instant.parse("2026-10-30T17:30:00Z");
    private static final ClientContact AMELIA = new ClientContact("6be302d5-0a47-4b51-afa9-2a2f20c92d7c", "Amelia Tan", "amelia@example.com");
    private static final String TRANSCRIPT = """
        Maya Lim: Hi Mrs Tan.
        Amelia Tan: My daughter Rachel is getting married in March.
        Maya Lim: I'll send you the new rates by Friday.
        """;
    private static final String ANSWER = """
        {"moments": [{"kind": "FAMILY", "about": "Rachel's wedding", "quote": "getting married in March", "when": {"month": 3}}],
         "promises": [{"what": "Send rates", "quote": "send you the new rates by Friday", "when": {"weekday": "FRIDAY"}}]}
        """;

    private final ClientDirectoryPort directory = mock(ClientDirectoryPort.class);
    // Real default methods, so the features' ask() reaches the stubbed complete().
    private final LanguageModelPort model = mock(LanguageModelPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private final SpeechToTextPort speech = mock(SpeechToTextPort.class);
    private final AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
    private final ClientMemoryService service = new ClientMemoryService(directory, model, speech, audits, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(model.isEnabled()).thenReturn(true);
        when(model.modelId()).thenReturn("nova-lite");
        when(directory.myClient(AMELIA.clientId())).thenReturn(Optional.of(AMELIA));
    }

    @Test
    void readsATranscriptWithTheAgentsChosenSpeakerAndAuditsWithoutText() {
        when(model.complete(anyString(), anyString(), anyInt(), anyDouble())).thenReturn(ANSWER);

        ClientMemoryService.Reading reading = service.read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, "maya lim", null);

        assertThat(reading.meetingDate()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(reading.speakers()).containsExactly("Maya Lim", "Amelia Tan");
        assertThat(reading.agentSpeaker()).isEqualTo("Maya Lim");
        assertThat(reading.moments()).extracting(ClientMemoryChecks.Moment::remindOn).containsExactly(LocalDate.of(2027, 2, 15));
        assertThat(reading.promises()).extracting(ClientMemoryChecks.Promise::dueOn).containsExactly(LocalDate.of(2026, 11, 6));
        assertThat(reading.modelId()).isEqualTo("nova-lite");

        ArgumentCaptor<AuditOutbox> audit = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("CASE_CLIENT_MEMORY_READ");
        assertThat(audit.getValue().clientId()).isEqualTo(AMELIA.clientId());
        assertThat(audit.getValue().caseId()).isNull();
    }

    @Test
    void aTranscriptWithSpeakersNeedsTheAgentToSayWhichIsThem() {
        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, null, null))
            .isInstanceOf(CaseValidationException.class).hasMessage("Choose which speaker is you");
        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, "Bob", null))
            .isInstanceOf(CaseValidationException.class);
        verify(model, never()).complete(anyString(), anyString(), anyInt(), anyDouble());
    }

    @Test
    void aDebriefNeedsNoSpeaker() {
        when(model.complete(anyString(), anyString(), anyInt(), anyDouble())).thenReturn("{\"moments\": [], \"promises\": []}");

        ClientMemoryService.Reading reading = service.read("agent-1", AMELIA.clientId(), Source.DEBRIEF,
            "Met Amelia. Nothing much to note.", null, LocalDate.of(2026, 10, 29));

        assertThat(reading.speakers()).isEmpty();
        assertThat(reading.agentSpeaker()).isNull();
        assertThat(reading.meetingDate()).isEqualTo(LocalDate.of(2026, 10, 29));
    }

    @Test
    void onlyTheAgentsOwnClientsAreRead() {
        when(directory.myClient("someone-else")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.read("agent-1", "someone-else", Source.DEBRIEF, "Her son starts NS soon.", null, null))
            .isInstanceOf(CaseAccessDeniedException.class);
        verify(model, never()).complete(anyString(), anyString(), anyInt(), anyDouble());
        verifyNoInteractions(audits);
    }

    @Test
    void checksTheTextAndTheDayBeforeAskingTheModel() {
        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.DEBRIEF, "  hi  ", null, null))
            .isInstanceOf(CaseValidationException.class).hasMessage("Write a few lines first");
        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.DEBRIEF, "Her son starts NS soon.", null,
            LocalDate.of(2026, 11, 1))).isInstanceOf(CaseValidationException.class).hasMessage("The meeting can't be in the future");
        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.DEBRIEF, "Her son starts NS soon.", null,
            LocalDate.of(2025, 10, 1))).isInstanceOf(CaseValidationException.class);
        verifyNoInteractions(directory);
    }

    @Test
    void withTheModelOffNothingIsRead() {
        when(model.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.DEBRIEF, "Her son starts NS soon.", null, null))
            .isInstanceOf(ClientMemoryException.ModelOff.class);
        verifyNoInteractions(directory, audits);
    }

    @Test
    void asksOnceMoreAfterAnUnusableAnswerThenGivesUp() {
        when(model.complete(anyString(), anyString(), anyInt(), anyDouble())).thenReturn("not json", ANSWER);
        assertThat(service.read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, "Maya Lim", null).moments()).hasSize(1);

        when(model.complete(anyString(), anyString(), anyInt(), anyDouble())).thenReturn("not json");
        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, "Maya Lim", null))
            .isInstanceOf(ClientMemoryException.Unreadable.class);

        when(model.complete(anyString(), anyString(), anyInt(), anyDouble())).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(() -> service.read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, "Maya Lim", null))
            .isInstanceOf(ClientMemoryException.Unavailable.class);
        verify(audits, times(1)).save(any());
    }

    @Test
    void speakingNeedsTheModelAndSpeechAndOnlyForTheAgentsOwnClient() {
        SpeechToTextPort.LiveSession session = new SpeechToTextPort.LiveSession("wss://example", "en-GB", 16_000, NOW.plusSeconds(300));
        when(speech.isEnabled()).thenReturn(true);
        when(speech.open()).thenReturn(session);

        assertThat(service.listen("agent-1", AMELIA.clientId())).isEqualTo(session);
        assertThat(service.options()).isEqualTo(new ClientMemoryService.Options(true, true));

        when(directory.myClient("someone-else")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.listen("agent-1", "someone-else")).isInstanceOf(CaseAccessDeniedException.class);

        when(speech.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> service.listen("agent-1", AMELIA.clientId())).isInstanceOf(ClientMemoryException.SpeechOff.class);
        assertThat(service.options()).isEqualTo(new ClientMemoryService.Options(true, false));

        when(model.isEnabled()).thenReturn(false);
        when(speech.isEnabled()).thenReturn(true);
        assertThatThrownBy(() -> service.listen("agent-1", AMELIA.clientId())).isInstanceOf(ClientMemoryException.ModelOff.class);
        assertThat(service.options()).isEqualTo(new ClientMemoryService.Options(false, false));
        verify(speech, times(1)).open();

        // Only the one session opened is audited: the client and the agent, with no audio or words.
        ArgumentCaptor<AuditOutbox> audit = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(audits, times(1)).save(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("CASE_CLIENT_MEMORY_SPEECH_STARTED");
        assertThat(audit.getValue().clientId()).isEqualTo(AMELIA.clientId());
        assertThat(audit.getValue().actorId()).isEqualTo("agent-1");
        assertThat(audit.getValue().caseId()).isNull();
        assertThat(audit.getValue().reasonCode()).isNull();
    }

    @Test
    void eachReadingCallWritesOneMetricLineWithItsOutcome() {
        MeteredBedrock bedrock = new MeteredBedrock().answers("not json", ANSWER);
        new ClientMemoryService(directory, bedrock.model(), speech, audits, Clock.fixed(NOW, ZoneOffset.UTC))
            .read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, "Maya Lim", null);
        assertThat(bedrock.outcomes("client-memory")).containsExactly("blocked", "ok");

        MeteredBedrock down = new MeteredBedrock().fails(MeteredBedrock.timeout()).fails(MeteredBedrock.unavailable());
        assertThatThrownBy(() -> new ClientMemoryService(directory, down.model(), speech, audits, Clock.fixed(NOW, ZoneOffset.UTC))
            .read("agent-1", AMELIA.clientId(), Source.TRANSCRIPT, TRANSCRIPT, "Maya Lim", null))
            .isInstanceOf(ClientMemoryException.Unavailable.class);
        assertThat(down.outcomes("client-memory")).containsExactly("timeout", "fallback");
    }
}
