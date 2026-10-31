package com.scrooge.crm.clientmanagement.domain.client;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * An Agent marked a reminder done, or snoozed it to a later day. The reminder itself is not stored:
 * birthdays and anniversaries are worked out from the client, a note reminder from its note. The key
 * names one occurrence, such as {@code BIRTHDAY:2026-11-05} or {@code NOTE:<note id>}.
 */
@Entity
@Table(name = "client_reminder_state")
public class ClientReminderState {

    @Embeddable
    public static class Key implements Serializable {
        @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
        private String legalEntityId;

        @Column(name = "client_id", nullable = false, updatable = false)
        private UUID clientId;

        @Column(name = "reminder_key", nullable = false, updatable = false, length = 80)
        private String reminderKey;

        protected Key() {
        }

        public Key(String legalEntityId, UUID clientId, String reminderKey) {
            this.legalEntityId = legalEntityId;
            this.clientId = clientId;
            this.reminderKey = reminderKey;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && legalEntityId.equals(key.legalEntityId)
                && clientId.equals(key.clientId) && reminderKey.equals(key.reminderKey);
        }

        @Override
        public int hashCode() {
            return Objects.hash(legalEntityId, clientId, reminderKey);
        }
    }

    @EmbeddedId
    private Key id;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private ReminderStatus status;

    @Column(name = "snoozed_until")
    private LocalDate snoozedUntil;

    @Column(name = "acted_by", nullable = false, length = 100)
    private String actedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ClientReminderState() {
    }

    ClientReminderState(Key id) {
        this.id = id;
    }

    void set(ReminderStatus status, LocalDate snoozedUntil, String actedBy, Instant now) {
        this.status = status;
        this.snoozedUntil = status == ReminderStatus.SNOOZED ? snoozedUntil : null;
        this.actedBy = actedBy;
        this.updatedAt = now;
    }

    public UUID clientId() {
        return id.clientId;
    }

    public String reminderKey() {
        return id.reminderKey;
    }

    public ReminderStatus status() {
        return status;
    }

    public LocalDate snoozedUntil() {
        return snoozedUntil;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
