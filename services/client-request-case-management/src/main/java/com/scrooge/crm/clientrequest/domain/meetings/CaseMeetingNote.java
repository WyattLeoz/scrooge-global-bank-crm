package com.scrooge.crm.clientrequest.domain.meetings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.json.JsonMapper;

/**
 * The checked facts of one meeting, on one case. Soft deleted; holds no transcript. Notes are added from the AI notetaker;
 * notes added from Fireflies before it was removed keep {@code FIREFLIES} as their provider.
 */
@Entity
@Table(name = "case_meeting_note")
public class CaseMeetingNote {

    public static final String NOTETAKER = "NOTETAKER";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Id
    private UUID id;

    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Column(nullable = false, updatable = false)
    private String provider;

    @Column(name = "external_meeting_id", nullable = false, updatable = false)
    private String externalMeetingId;

    @Column(name = "calendar_event_id", updatable = false)
    private String calendarEventId;

    @Column(nullable = false, updatable = false)
    private String title;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "duration_seconds", updatable = false)
    private Integer durationSeconds;

    @Column(name = "source_url", updatable = false)
    private String sourceUrl;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String summary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false, columnDefinition = "jsonb")
    private String facts;

    @Column(name = "model_id", nullable = false, updatable = false)
    private String modelId;

    @Column(name = "added_by", nullable = false, updatable = false)
    private String addedBy;

    @Column(name = "added_at", nullable = false, updatable = false)
    private Instant addedAt;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected CaseMeetingNote() {
    }

    public CaseMeetingNote(UUID caseId, Meeting meeting, MeetingFacts facts, String modelId, String addedBy, Instant now) {
        this.id = UUID.randomUUID();
        this.caseId = caseId;
        this.provider = NOTETAKER;
        this.externalMeetingId = meeting.externalId();
        this.calendarEventId = meeting.calendarEventId();
        this.title = meeting.title();
        this.startedAt = meeting.startedAt();
        this.durationSeconds = meeting.durationSeconds();
        this.sourceUrl = meeting.sourceUrl();
        this.summary = facts.summary();
        this.facts = JSON.writeValueAsString(facts);
        this.modelId = modelId;
        this.addedBy = addedBy;
        this.addedAt = now;
    }

    /** The meeting as the notetaker and the agent's Calendar describe it: what a note remembers of it. */
    public record Meeting(String externalId, String calendarEventId, String title, Instant startedAt,
                          Integer durationSeconds, String sourceUrl) {
    }

    public void remove(Instant now) {
        this.removedAt = now;
    }

    public UUID id() {
        return id;
    }

    public UUID caseId() {
        return caseId;
    }

    public String provider() {
        return provider;
    }

    public String externalMeetingId() {
        return externalMeetingId;
    }

    public String calendarEventId() {
        return calendarEventId;
    }

    public String title() {
        return title;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Integer durationSeconds() {
        return durationSeconds;
    }

    public String sourceUrl() {
        return sourceUrl;
    }

    public String summary() {
        return summary;
    }

    public String modelId() {
        return modelId;
    }

    public String addedBy() {
        return addedBy;
    }

    public Instant addedAt() {
        return addedAt;
    }

    public MeetingFacts facts() {
        return JSON.readValue(facts, MeetingFacts.class);
    }
}
