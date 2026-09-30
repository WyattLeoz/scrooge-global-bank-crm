package com.scrooge.crm.meetingcopilot.domain.meeting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An upcoming (or past) client meeting an Agent is preparing for.
 *
 * <p>{@link #origin} tracks where the meeting record itself came from - the
 * CRM, or an approved connected calendar. This is not the same thing as a
 * {@code ContextItem}'s source, which tracks where a piece of gathered
 * CONTEXT came from, not the meeting record.
 */
@Entity
@Table(name = "meeting")
public class Meeting {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private UUID agentId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "scheduled_start", nullable = false)
    private Instant scheduledStart;

    @Column(name = "scheduled_end", nullable = false)
    private Instant scheduledEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin", nullable = false, length = 20, updatable = false)
    private MeetingOrigin origin;

    @Column(name = "external_ref", updatable = false, length = 255)
    private String externalRef;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For JPA only. */
    protected Meeting() {
    }

    private Meeting(
            UUID id, UUID agentId, UUID clientId, String title,
            Instant scheduledStart, Instant scheduledEnd,
            MeetingOrigin origin, String externalRef, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.agentId = Objects.requireNonNull(agentId, "agentId");
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.title = Objects.requireNonNull(title, "title");
        this.scheduledStart = Objects.requireNonNull(scheduledStart, "scheduledStart");
        this.scheduledEnd = Objects.requireNonNull(scheduledEnd, "scheduledEnd");
        if (!scheduledEnd.isAfter(scheduledStart)) {
            throw new IllegalArgumentException("scheduledEnd must be after scheduledStart");
        }
        this.origin = Objects.requireNonNull(origin, "origin");
        this.externalRef = externalRef;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /**
     * Records a meeting an Agent is preparing for.
     *
     * @param externalRef the calendar event ID when {@code origin} is
     *                     {@link MeetingOrigin#CALENDAR}; {@code null} for a
     *                     CRM-native meeting, which has no external identity
     */
    public static Meeting schedule(
            UUID id, UUID agentId, UUID clientId, String title,
            Instant scheduledStart, Instant scheduledEnd,
            MeetingOrigin origin, String externalRef, Instant now) {
        return new Meeting(id, agentId, clientId, title, scheduledStart, scheduledEnd, origin, externalRef, now);
    }

    public UUID id() {
        return id;
    }

    public UUID agentId() {
        return agentId;
    }

    public UUID clientId() {
        return clientId;
    }

    public String title() {
        return title;
    }

    public Instant scheduledStart() {
        return scheduledStart;
    }

    public Instant scheduledEnd() {
        return scheduledEnd;
    }

    public MeetingOrigin origin() {
        return origin;
    }

    public String externalRef() {
        return externalRef;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
