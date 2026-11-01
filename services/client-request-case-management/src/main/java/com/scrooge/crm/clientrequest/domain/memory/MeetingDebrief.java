package com.scrooge.crm.clientrequest.domain.memory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** An agent's answer to the prompt to debrief a meeting with one of their clients, so it is asked once. */
@Entity
@Table(name = "client_meeting_debrief")
public class MeetingDebrief {

    public enum Outcome { DEBRIEFED, DISMISSED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private String eventId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private String clientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, updatable = false)
    private Outcome outcome;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    protected MeetingDebrief() {
    }

    public MeetingDebrief(String agentId, String eventId, String clientId, Outcome outcome, Instant recordedAt) {
        this.agentId = agentId;
        this.eventId = eventId;
        this.clientId = clientId;
        this.outcome = outcome;
        this.recordedAt = recordedAt;
    }

    public String eventId() {
        return eventId;
    }

    public String clientId() {
        return clientId;
    }

    public Outcome outcome() {
        return outcome;
    }
}
