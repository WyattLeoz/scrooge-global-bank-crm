package com.scrooge.crm.usermanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditEventTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ACTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TARGET_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final Instant OCCURRED_AT = Instant.parse("2026-09-12T01:00:00Z");
    private static final CorrelationId CORRELATION_ID = new CorrelationId("req-1");

    private static AuditEvent event(AuditPayload payload) {
        return new AuditEvent(EVENT_ID, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, payload);
    }

    @Test
    void everyRequiredFieldIsMandatory() {
        assertThatThrownBy(() -> new AuditEvent(null, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AuditEvent(EVENT_ID, null, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AuditEvent(EVENT_ID, AuditAction.USER_CREATED, null,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AuditEvent(EVENT_ID, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, null, CORRELATION_ID, AuditPayload.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AuditEvent(EVENT_ID, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, null, AuditPayload.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AuditEvent(EVENT_ID, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void actorAndTargetMayBeAbsentForASystemOriginatedEvent() {
        AuditEvent systemEvent = new AuditEvent(EVENT_ID, AuditAction.USER_SESSIONS_TERMINATED,
                AuditOutcome.SUCCEEDED, null, null, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty());

        assertThat(systemEvent.actorUserId()).isNull();
        assertThat(systemEvent.targetUserId()).isNull();
    }

    @Test
    void equalEventsDigestIdentically() {
        assertThat(event(AuditPayload.empty()).contentDigest())
                .isEqualTo(event(AuditPayload.empty()).contentDigest());
    }

    @Test
    void aDifferentPayloadChangesTheDigest() {
        // This is what lets the final store refuse to replace an existing event ID
        // with different content while still treating an identical retry as done.
        AuditPayload changed = AuditPayload.of(
                AuditChangeSet.of(new AuditChange(AuditField.ROLE, "AGENT", "ADMIN")));

        assertThat(event(changed).contentDigest()).isNotEqualTo(event(AuditPayload.empty()).contentDigest());
    }

    @Test
    void anyChangedFieldChangesTheDigest() {
        String baseline = event(AuditPayload.empty()).contentDigest();

        assertThat(new AuditEvent(EVENT_ID, AuditAction.USER_DISABLED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()).contentDigest())
                .isNotEqualTo(baseline);
        assertThat(new AuditEvent(EVENT_ID, AuditAction.USER_ROLE_CHANGED, AuditOutcome.DENIED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()).contentDigest())
                .isNotEqualTo(baseline);
        assertThat(new AuditEvent(EVENT_ID, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                TARGET_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()).contentDigest())
                .isNotEqualTo(baseline);
        assertThat(new AuditEvent(EVENT_ID, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, ACTOR_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()).contentDigest())
                .isNotEqualTo(baseline);
        assertThat(new AuditEvent(EVENT_ID, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT.plusSeconds(1), CORRELATION_ID, AuditPayload.empty())
                .contentDigest())
                .isNotEqualTo(baseline);
        assertThat(new AuditEvent(EVENT_ID, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, new CorrelationId("req-2"), AuditPayload.empty())
                .contentDigest())
                .isNotEqualTo(baseline);
    }

    @Test
    void theDigestExcludesTheEventIdSoARetryOfTheSameEventMatches() {
        AuditEvent other = new AuditEvent(UUID.randomUUID(), AuditAction.USER_ROLE_CHANGED,
                AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID,
                AuditPayload.empty());

        assertThat(other.contentDigest()).isEqualTo(event(AuditPayload.empty()).contentDigest());
    }

    @Test
    void toStringExcludesThePayload() {
        AuditPayload payload = AuditPayload.of(
                AuditChangeSet.of(AuditChange.set(AuditField.EMAIL, "secret@example.invalid")));

        assertThat(event(payload).toString())
                .contains(EVENT_ID.toString())
                .doesNotContain("secret@example.invalid");
    }
}
