package com.scrooge.crm.clientrequest.domain.notetaker;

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
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The AI notetaker for client meetings on Google Meet. The agent confirms the client agreed, and a bot joins the call as a
 * named participant; the call's audio is transcribed in AWS Singapore and no audio is kept. After the meeting the agent
 * reads the transcript into client memory. The transcript stays in the notetaker only until the agent answers the debrief
 * prompt, or at most 48 hours after the meeting, and never in this service's tables. Who confirmed consent, and when, is
 * audited, as are each read of a transcript and each deletion; never anything said.
 */
@Service
public class NotetakerService {

    /** The bot joins straight away, so it is sent only shortly before the meeting starts, or during it. */
    public static final Duration JOINS_FROM = Duration.ofMinutes(15);
    /** As long as the prompt to debrief a meeting stays. */
    static final Duration KEPT_FOR = Duration.ofHours(48);
    /** Bots asked about each time the agent's meetings are read. */
    static final int REFRESH_AT_MOST = 10;
    static final int PURGE_AT_MOST = 50;
    /** Why a transcript was deleted, as the audit's reason code. */
    static final String PURGED_AFTER_DEBRIEF = "DEBRIEF_ANSWERED";
    static final String PURGED_TO_SEND_AGAIN = "NOTETAKER_SENT_AGAIN";
    static final String PURGED_AFTER_STOP = "NOTETAKER_STOPPED";
    static final String PURGED_AFTER_48_HOURS = "KEPT_48_HOURS";
    static final String PURGED_AFTER_ERASURE = "CLIENT_ERASED";
    private static final Logger log = LoggerFactory.getLogger(NotetakerService.class);

    private final NotetakerPort notetaker;
    private final MeetingNotetakerRepository notetakers;
    private final ClientAgendaService agenda;
    private final ClientDirectoryPort directory;
    private final AuditOutboxRepository audits;
    private final TransactionOperations transactions;
    private final Clock clock;

    public NotetakerService(NotetakerPort notetaker, MeetingNotetakerRepository notetakers, ClientAgendaService agenda,
                            ClientDirectoryPort directory, AuditOutboxRepository audits, TransactionOperations transactions,
                            Clock clock) {
        this.notetaker = notetaker;
        this.notetakers = notetakers;
        this.agenda = agenda;
        this.directory = directory;
        this.audits = audits;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** The transcript to read into client memory, and the speaker taken to be the agent when that is clear. */
    public record Transcript(UUID notetakerId, String clientId, String text, List<String> speakers, String agentSpeaker) {

        public Transcript {
            speakers = List.copyOf(speakers);
        }
    }

    /**
     * Sends a bot into the agent's upcoming Google Meet call with one of their clients, once the agent confirms the
     * client agreed. Audited with who confirmed and when.
     */
    public NotetakerView send(String agentId, String eventId, String clientId, boolean clientAgreed) {
        if (!notetaker.isEnabled()) {
            throw new NotetakerException.Off();
        }
        if (!clientAgreed) {
            throw new CaseValidationException("clientAgreed", "Confirm the client agreed to the notetaker first");
        }
        Joinable meeting = agenda.joinable(agentId, eventId, clientId)
            .orElseThrow(() -> new NotetakerException.NotOffered("That meeting is not coming up in your calendar."));
        Instant now = clock.instant();
        if (meeting.meetUrl() == null) {
            throw new NotetakerException.NotOffered("The notetaker joins Google Meet calls, and this meeting has no Meet link.");
        }
        if (meeting.clients() > 1) {
            throw new NotetakerException.NotOffered("The notetaker joins meetings with one of your clients, and this one has "
                + meeting.clients() + ".");
        }
        if (now.isBefore(meeting.meeting().startsAt().minus(JOINS_FROM))) {
            throw new NotetakerException.NotOffered("The notetaker can be sent from " + JOINS_FROM.toMinutes()
                + " minutes before the meeting starts.");
        }
        MeetingNotetaker existing = notetakers.findByAgentIdAndEventId(agentId, eventId).orElse(null);
        if (existing != null && (MeetingNotetaker.Status.LIVE.contains(existing.status()) || existing.status() == MeetingNotetaker.Status.ENDED)) {
            return NotetakerView.of(existing);
        }
        if (existing != null && existing.purgedAt() == null && !purge(existing, now, PURGED_TO_SEND_AGAIN)) {
            throw new NotetakerException.Busy("The last notetaker is still leaving the call. Try again in a minute.");
        }

        String botId = notetaker.send(meeting.meetUrl());
        try {
            MeetingNotetaker sent = transactions.execute(status -> {
                MeetingNotetaker row = existing == null
                    ? new MeetingNotetaker(agentId, eventId, clientId, botId, now)
                    : notetakers.findById(existing.id()).orElseThrow();
                if (existing != null) {
                    row.sent(clientId, botId, now);
                }
                audits.save(AuditOutbox.clientMemoryNotetakerSent(clientId, agentId, now));
                return notetakers.saveAndFlush(row);
            });
            // Counted on the notetaker dashboard from this line, like the joins and failures below. Nothing identifying.
            log.info("Notetaker sent to a call");
            return NotetakerView.of(sent);
        } catch (RuntimeException e) {
            // Not recorded, so not audited: the bot must not stay in the call.
            stopQuietly(botId);
            throw e;
        }
    }

    /** The agent takes the bot out of the call, as when the client changed their mind. Its transcript is not offered. */
    public void stop(String agentId, UUID notetakerId) {
        MeetingNotetaker row = own(agentId, notetakerId);
        if (row.status() == MeetingNotetaker.Status.STOPPED) {
            return;
        }
        if (MeetingNotetaker.Status.LIVE.contains(row.status())) {
            notetaker.stop(row.botId());
        }
        Instant now = clock.instant();
        transactions.executeWithoutResult(status -> {
            row.stopped(now);
            notetakers.save(row);
            audits.save(AuditOutbox.clientMemoryNotetakerStopped(row.clientId(), agentId, now));
        });
    }

    /** Asks the notetaker how the agent's live bots are doing. A notetaker that can't be reached leaves them as they were. */
    public void refresh(String agentId) {
        if (!notetaker.isEnabled()) {
            return;
        }
        Instant now = clock.instant();
        for (MeetingNotetaker row : notetakers.findByAgentIdAndStatusInAndSentAtAfterOrderBySentAtDesc(agentId,
                MeetingNotetaker.Status.LIVE, now.minus(Duration.ofDays(1)), Limit.of(REFRESH_AT_MOST))) {
            try {
                see(row, notetaker.status(row.botId()), now);
                notetakers.save(row);
            } catch (NotetakerException.Unavailable e) {
                log.warn("Notetaker status could not be read: {}", e.getCause() == null ? "" : e.getCause().getClass().getSimpleName());
                return;
            }
        }
    }

    /** What the bot heard in a meeting that has ended, with the speakers in the order they first spoke and the client's name. */
    public record Heard(MeetingNotetaker notetaker, List<Line> lines, List<String> speakers, String clientName) {

        public Heard {
            lines = List.copyOf(lines);
            speakers = List.copyOf(speakers);
        }
    }

    public boolean isEnabled() {
        return notetaker.isEnabled();
    }

    /** The agent's meetings with this client whose transcript can still be read, latest first. None with the notetaker off. */
    public List<MeetingNotetaker> transcripts(String agentId, String clientId) {
        if (!notetaker.isEnabled() || clientId == null) {
            return List.of();
        }
        return notetakers.findByAgentIdAndClientIdAndStatusAndPurgedAtIsNullOrderBySentAtDesc(agentId, clientId,
            MeetingNotetaker.Status.ENDED).stream().filter(MeetingNotetaker::transcriptReady).toList();
    }

    /** What the bot heard in a meeting that has ended, for the agent to read into client memory. Nothing is kept here. */
    public Transcript transcript(String agentId, UUID notetakerId) {
        Heard heard = heard(agentId, notetakerId);
        return new Transcript(heard.notetaker().id(), heard.notetaker().clientId(), NotetakerTranscripts.webVtt(heard.lines()),
            heard.speakers(), NotetakerTranscripts.agentSpeaker(heard.speakers(), heard.clientName()));
    }

    /**
     * What the bot heard in a meeting that has ended, for client memory or a case's meeting notes. Nothing is kept here;
     * each read is audited with the client and the agent.
     */
    public Heard heard(String agentId, UUID notetakerId) {
        MeetingNotetaker row = own(agentId, notetakerId);
        if (row.purgedAt() != null || row.deleteRequestedAt() != null) {
            throw new NotetakerException.NoTranscript("The notetaker's transcript has been deleted.");
        }
        if (MeetingNotetaker.Status.LIVE.contains(row.status())) {
            see(row, notetaker.status(row.botId()), clock.instant());
            notetakers.save(row);
        }
        if (row.status() != MeetingNotetaker.Status.ENDED) {
            throw new NotetakerException.NoTranscript(MeetingNotetaker.Status.LIVE.contains(row.status())
                ? "The transcript is ready once the notetaker has left the call."
                : "There is no transcript from this notetaker.");
        }
        ClientContact client = directory.myClient(row.clientId()).orElseThrow(() -> new CaseAccessDeniedException(agentId, row.clientId()));
        List<Line> lines = notetaker.transcript(row.botId());
        List<String> speakers = NotetakerTranscripts.speakers(lines);
        if (speakers.isEmpty()) {
            throw new NotetakerException.NoTranscript("The notetaker heard nothing in this meeting.");
        }
        audits.save(AuditOutbox.clientMemoryTranscriptRead(row.clientId(), agentId, clock.instant()));
        return new Heard(row, lines, speakers, client.name());
    }

    /** The agent answered the debrief prompt for this meeting, so the transcript is deleted now rather than in 48 hours. */
    public void release(String agentId, String eventId) {
        if (!notetaker.isEnabled()) {
            return;
        }
        notetakers.findByAgentIdAndEventId(agentId, eventId)
            .filter(row -> row.purgedAt() == null && !MeetingNotetaker.Status.LIVE.contains(row.status()))
            .ifPresent(row -> purge(row, clock.instant(), PURGED_AFTER_DEBRIEF));
    }

    /**
     * Deletes transcripts that are due: bots the agent took out, and meetings that ended (or bots sent) over 48 hours ago.
     * A bot still in a call by then is taken out first. Returns how many were deleted.
     */
    public int purgeDue() {
        if (!notetaker.isEnabled()) {
            return 0;
        }
        Instant now = clock.instant();
        int purged = 0;
        for (MeetingNotetaker row : notetakers.findToPurge(now.minus(KEPT_FOR), Limit.of(PURGE_AT_MOST))) {
            try {
                if (MeetingNotetaker.Status.LIVE.contains(row.status())) {
                    see(row, notetaker.status(row.botId()), now);
                    if (MeetingNotetaker.Status.LIVE.contains(row.status())) {
                        notetaker.stop(row.botId());
                    }
                    notetakers.save(row);
                }
                String reason = row.status() == MeetingNotetaker.Status.STOPPED ? PURGED_AFTER_STOP
                    : row.deleteRequestedAt() != null && !row.dueBy(now.minus(KEPT_FOR)) ? PURGED_AFTER_DEBRIEF
                    : PURGED_AFTER_48_HOURS;
                if (purge(row, now, reason)) {
                    purged++;
                }
            } catch (NotetakerException.Unavailable e) {
                log.warn("Notetaker transcripts could not be deleted now; trying again later");
                break;
            }
        }
        return purged;
    }

    /**
     * The client was erased: every bot still in a call with them is taken out, and each transcript is deleted from the
     * notetaker now rather than after 48 hours. The row is marked stopped first, so the transcript is no longer offered
     * and one the notetaker can't delete now is deleted by the sweep, which takes stopped bots. Returns how many
     * transcripts were deleted now.
     */
    public int forgetClient(String clientId) {
        Instant now = clock.instant();
        int purged = 0;
        for (MeetingNotetaker row : notetakers.findByClientIdAndPurgedAtIsNull(clientId)) {
            if (notetaker.isEnabled() && MeetingNotetaker.Status.LIVE.contains(row.status())) {
                try {
                    notetaker.stop(row.botId());
                } catch (RuntimeException e) {
                    log.warn("A notetaker could not be taken out of a call now: {}", e.getClass().getSimpleName());
                }
            }
            row.stopped(now);
            notetakers.save(row);
            if (notetaker.isEnabled() && purge(row, now, PURGED_AFTER_ERASURE)) {
                purged++;
            }
        }
        return purged;
    }

    /**
     * Deletes the transcript from the notetaker, then records that and audits it, by the system, in one transaction. A
     * meeting that ended stops offering its transcript first, so one the notetaker has not confirmed deleting can't be read
     * while the sweep keeps trying.
     */
    private boolean purge(MeetingNotetaker row, Instant now, String reason) {
        if (row.status() == MeetingNotetaker.Status.ENDED && row.deleteRequestedAt() == null) {
            row.deleteRequested(now);
            notetakers.save(row);
        }
        try {
            if (!notetaker.purge(row.botId())) {
                return false;
            }
        } catch (NotetakerException.Unavailable e) {
            log.warn("A notetaker transcript could not be deleted now; the sweep tries again");
            return false;
        }
        transactions.executeWithoutResult(status -> {
            row.purged(now);
            notetakers.save(row);
            audits.save(AuditOutbox.clientMemoryTranscriptPurged(row.clientId(), reason, now));
        });
        return true;
    }

    /** What the notetaker says about a bot now, and a line for the dashboard when it got into the call or never did. */
    private void see(MeetingNotetaker row, BotStatus bot, Instant now) {
        boolean joined = row.joinedAt() != null;
        MeetingNotetaker.Status was = row.status();
        row.seen(bot, now);
        if (!joined && row.joinedAt() != null) {
            log.info("Notetaker joined a call");
        } else if (!joined && was != row.status() && row.status() == MeetingNotetaker.Status.FAILED) {
            log.info("Notetaker failed to join a call");
        } else if (joined && MeetingNotetaker.Status.LIVE.contains(was) && row.status() == MeetingNotetaker.Status.FAILED) {
            log.warn("Notetaker dropped out of a call");
        }
    }

    private void stopQuietly(String botId) {
        try {
            notetaker.stop(botId);
        } catch (RuntimeException e) {
            log.error("A notetaker that could not be recorded could not be taken out of its call: {}", e.getClass().getSimpleName());
        }
    }

    private MeetingNotetaker own(String agentId, UUID notetakerId) {
        if (!notetaker.isEnabled()) {
            throw new NotetakerException.Off();
        }
        return notetakers.findByIdAndAgentId(notetakerId, agentId).orElseThrow(NotetakerException.NotFound::new);
    }
}
