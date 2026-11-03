package com.scrooge.crm.clientrequest.domain.memory;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.CaseAccessDeniedException;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.classification.AiFeature;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientDirectoryPort;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Client memory from a conversation: the agent gives a meeting transcript or a few typed lines about one of their
 * clients, and gets back the moments and promises worth coming back to, each with the day to be reminded. Nothing is
 * stored here and the text is dropped once read: the agent picks what to keep, and it is kept as client notes in Client
 * Management. The text, the prompt and the answer are never logged.
 */
@Service
public class ClientMemoryService {

    static final double TEMPERATURE = 0.0;
    static final int MIN_CHARS = 10;
    static final int MAX_MEETING_AGE_DAYS = 366;
    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");
    private static final Logger log = LoggerFactory.getLogger(ClientMemoryService.class);

    private final ClientDirectoryPort directory;
    private final LanguageModelPort model;
    private final SpeechToTextPort speech;
    private final AuditOutboxRepository audits;
    private final Clock clock;

    public ClientMemoryService(ClientDirectoryPort directory, LanguageModelPort model, SpeechToTextPort speech,
                               AuditOutboxRepository audits, Clock clock) {
        this.directory = directory;
        this.model = model;
        this.speech = speech;
        this.audits = audits;
        this.clock = clock;
    }

    /** What this deployment can do: read text needs the model, and speaking also needs speech to text. */
    public record Options(boolean reading, boolean speaking) {
    }

    public Options options() {
        return new Options(model.isEnabled(), model.isEnabled() && speech.isEnabled());
    }

    /**
     * A short-lived address for the browser to stream the agent's own spoken notes about one of their clients to the
     * speech service and read the words back. The words come back to the agent, who reads them with {@link #read}. Each
     * session opened is audited with the client and the agent; no audio and no words are recorded.
     */
    public SpeechToTextPort.LiveSession listen(String agentId, String clientId) {
        if (!model.isEnabled()) {
            throw new ClientMemoryException.ModelOff();
        }
        if (!speech.isEnabled()) {
            throw new ClientMemoryException.SpeechOff();
        }
        ClientContact client = directory.myClient(clientId).orElseThrow(() -> new CaseAccessDeniedException(agentId, clientId));
        SpeechToTextPort.LiveSession session = speech.open();
        audits.save(AuditOutbox.clientMemorySpeechStarted(client.clientId(), agentId, clock.instant()));
        return session;
    }

    /** A meeting transcript with speakers, or the agent's own typed notes. */
    public enum Source { TRANSCRIPT, DEBRIEF }

    /**
     * @param speakers the transcript's speakers; empty for a debrief
     * @param agentSpeaker the speaker read as the agent; null for a debrief
     * @param shortened true when a long transcript was read without part of its middle
     * @param issues problems the client raised, for the agent to open as cases; nothing is opened here
     */
    public record Reading(String clientId, LocalDate meetingDate, List<String> speakers, String agentSpeaker, boolean shortened,
                          List<ClientMemoryChecks.Moment> moments, List<ClientMemoryChecks.Promise> promises,
                          List<ClientMemoryChecks.Issue> issues, String modelId) {
    }

    /**
     * Reads one conversation with one of the agent's own clients. Audited without any of the text.
     *
     * @param meetingDate the day it happened, in Singapore; today when null
     */
    public Reading read(String agentId, String clientId, Source source, String text, String agentSpeaker, LocalDate meetingDate) {
        LocalDate today = LocalDate.now(clock.withZone(SINGAPORE));
        LocalDate meeting = meetingDate == null ? today : meetingDate;
        String body = text == null ? "" : text.strip();
        if (body.length() < MIN_CHARS) {
            throw new CaseValidationException("text", source == Source.DEBRIEF ? "Write a few lines first" : "Paste or upload a transcript first");
        }
        if (body.length() > TranscriptText.MAX_CHARS) {
            throw new CaseValidationException("text", "This may be up to " + TranscriptText.MAX_CHARS + " characters");
        }
        if (meeting.isAfter(today)) {
            throw new CaseValidationException("meetingDate", "The meeting can't be in the future");
        }
        if (meeting.isBefore(today.minusDays(MAX_MEETING_AGE_DAYS))) {
            throw new CaseValidationException("meetingDate", "Pick a meeting from the past year");
        }
        if (!model.isEnabled()) {
            throw new ClientMemoryException.ModelOff();
        }
        ClientContact client = directory.myClient(clientId).orElseThrow(() -> new CaseAccessDeniedException(agentId, clientId));

        TranscriptText.Parsed parsed = source == Source.DEBRIEF ? TranscriptText.debrief(body) : TranscriptText.transcript(body);
        String agent = TranscriptText.AGENT;
        if (parsed.hasSpeakers()) {
            agent = agentSpeaker == null ? null : TranscriptText.speaker(parsed, agentSpeaker);
            if (agent == null) {
                throw new CaseValidationException("agentSpeaker", "Choose which speaker is you");
            }
        }
        boolean timed = parsed.hasSpeakers() && parsed.sentences().stream().anyMatch(s -> s.startSeconds() > 0);
        ClientMemoryChecks.Prompt prompt = ClientMemoryChecks.prompt(parsed, agent, meeting, timed);
        ClientMemoryChecks.Found found = ask(prompt, parsed, agent, meeting, today, timed);

        audits.save(AuditOutbox.clientMemoryRead(client.clientId(), agentId, clock.instant()));
        return new Reading(client.clientId(), meeting, parsed.speakers(), parsed.hasSpeakers() ? agent : null, prompt.shortened(),
            found.moments(), found.promises(), found.issues(), model.modelId());
    }

    /** An answer that is not the expected JSON is asked for once more. */
    private ClientMemoryChecks.Found ask(ClientMemoryChecks.Prompt prompt, TranscriptText.Parsed parsed, String agent,
                                         LocalDate meeting, LocalDate today, boolean timed) {
        boolean answered = false;
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<ClientMemoryChecks.Found> found;
            try {
                found = model.ask(AiFeature.CLIENT_MEMORY, ClientMemoryChecks.SYSTEM_PROMPT, prompt.text(),
                    ClientMemoryChecks.MAX_TOKENS, TEMPERATURE,
                    answer -> ClientMemoryChecks.check(answer, parsed, agent, meeting, today, timed));
            } catch (RuntimeException e) {
                log.warn("Client memory reading with {} failed: {}", model.modelId(), e.getClass().getSimpleName());
                continue;
            }
            answered = true;
            if (found.isPresent()) {
                return found.get();
            }
            log.info("Client memory reading with {} gave an unusable answer (try {})", model.modelId(), attempt + 1);
        }
        throw answered ? new ClientMemoryException.Unreadable() : new ClientMemoryException.Unavailable();
    }
}
