package com.scrooge.crm.clientrequest.domain.notetaker;

import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.BotStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * A notetaker bot an agent sent to a meeting with one of their clients, after confirming the client agreed. Holds no link,
 * title or words: the bot's id in the notetaker is how its status and transcript are found.
 */
@Entity
@Table(name = "client_meeting_notetaker")
public class MeetingNotetaker {

    /** A bot that leaves this long before the meeting was due to end left early. */
    static final Duration EARLY = Duration.ofMinutes(5);
    /** A bot in a call that the notetaker has not answered for this long may have dropped out with its host. */
    static final Duration UNREACHED = Duration.ofMinutes(1);

    /** {@code STOPPED}: the agent took the bot out, as when the client changed their mind. */
    public enum Status {
        JOINING, WAITING, IN_CALL, ENDED, FAILED, STOPPED;

        /** Still joining or in the call, so worth asking the notetaker about. */
        public static final Set<Status> LIVE = Set.of(JOINING, WAITING, IN_CALL);

        static Status of(BotStatus bot) {
            return Status.valueOf(bot.name());
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private String eventId;

    @Column(name = "client_id", nullable = false)
    private String clientId;

    @Column(name = "bot_id", nullable = false)
    private String botId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status;

    @Column(name = "consent_confirmed_by", nullable = false)
    private String consentConfirmedBy;

    @Column(name = "consent_confirmed_at", nullable = false)
    private Instant consentConfirmedAt;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "purged_at")
    private Instant purgedAt;

    @Column(name = "joined_at")
    private Instant joinedAt;

    @Column(name = "seen_at")
    private Instant seenAt;

    @Column(name = "delete_requested_at")
    private Instant deleteRequestedAt;

    protected MeetingNotetaker() {
    }

    public MeetingNotetaker(String agentId, String eventId, String clientId, String botId, Instant consentConfirmedAt) {
        this.agentId = agentId;
        this.eventId = eventId;
        sent(clientId, botId, consentConfirmedAt);
    }

    /** A bot sent again after the last one failed or was taken out; the agent confirmed consent again. */
    void sent(String clientId, String botId, Instant consentConfirmedAt) {
        this.clientId = clientId;
        this.botId = botId;
        this.status = Status.JOINING;
        this.consentConfirmedBy = agentId;
        this.consentConfirmedAt = consentConfirmedAt;
        this.sentAt = consentConfirmedAt;
        this.endedAt = null;
        this.purgedAt = null;
        this.joinedAt = null;
        this.seenAt = consentConfirmedAt;
        this.deleteRequestedAt = null;
    }

    /** What the notetaker says now; a bot the agent stopped stays stopped. */
    void seen(BotStatus bot, Instant now) {
        if (status == Status.STOPPED) {
            return;
        }
        status = Status.of(bot);
        seenAt = now;
        if (status == Status.IN_CALL && joinedAt == null) {
            joinedAt = now;
        }
        if (!Status.LIVE.contains(status) && endedAt == null) {
            endedAt = now;
        }
    }

    void stopped(Instant now) {
        status = Status.STOPPED;
        if (endedAt == null) {
            endedAt = now;
        }
    }

    void purged(Instant now) {
        purgedAt = now;
    }

    /** The transcript's deletion was asked for: from now on it is not offered, deleted or not. */
    void deleteRequested(Instant now) {
        if (deleteRequestedAt == null) {
            deleteRequestedAt = now;
        }
    }

    /** Its meeting ended, or it was sent, before {@code cutoff}: the 48 hours are up. */
    boolean dueBy(Instant cutoff) {
        return (endedAt != null ? endedAt : sentAt).isBefore(cutoff);
    }

    public Instant deleteRequestedAt() {
        return deleteRequestedAt;
    }

    public UUID id() {
        return id;
    }

    public String agentId() {
        return agentId;
    }

    public String eventId() {
        return eventId;
    }

    public String clientId() {
        return clientId;
    }

    public String botId() {
        return botId;
    }

    public Status status() {
        return status;
    }

    public String consentConfirmedBy() {
        return consentConfirmedBy;
    }

    public Instant consentConfirmedAt() {
        return consentConfirmedAt;
    }

    public Instant sentAt() {
        return sentAt;
    }

    public Instant endedAt() {
        return endedAt;
    }

    public Instant purgedAt() {
        return purgedAt;
    }

    /** When the notetaker first said the bot was in the call; null if it never got in. */
    public Instant joinedAt() {
        return joinedAt;
    }

    /** When the notetaker last answered about this bot. */
    public Instant seenAt() {
        return seenAt;
    }

    /**
     * The bot got into the call and is not in it any more, or cannot be reached, while the meeting was still due to run:
     * its host died, or it was removed. Taken out by the agent is not dropped. What it heard up to then is still offered.
     */
    public Dropped dropped(Instant meetingEnds, Instant now) {
        if (joinedAt == null || status == Status.STOPPED || meetingEnds == null) {
            return Dropped.NO;
        }
        if (status == Status.IN_CALL) {
            return now.isBefore(meetingEnds) && seenAt != null && seenAt.isBefore(now.minus(UNREACHED)) ? Dropped.UNREACHED : Dropped.NO;
        }
        return !Status.LIVE.contains(status) && endedAt != null && endedAt.isBefore(meetingEnds.minus(EARLY)) ? Dropped.LEFT : Dropped.NO;
    }

    /** {@code LEFT}: out of the call before the meeting was due to end. {@code UNREACHED}: in the call, but not answering. */
    public enum Dropped { NO, LEFT, UNREACHED }

    /** The transcript can be read: the bot has left the call on its own and its deletion has not been asked for. */
    public boolean transcriptReady() {
        return status == Status.ENDED && purgedAt == null && deleteRequestedAt == null;
    }
}
