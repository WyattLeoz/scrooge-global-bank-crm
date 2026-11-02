package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class AuditEventTest {

    private static final UUID EVENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ACTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TARGET_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final Instant OCCURRED_AT = Instant.parse("2026-09-12T01:00:00Z");
    private static final CorrelationId CORRELATION_ID = new CorrelationId("req-1");

    private static AuditEvent event(AuditPayload payload) {
        return AuditEvent.of(EVENT_ID, AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED,
                ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, payload);
    }

    @Nested
    class Validation {

        @Test
        void everyRequiredFieldIsMandatory() {
            assertThatThrownBy(() -> AuditEvent.of(null, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                    ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> AuditEvent.of(EVENT_ID, null, AuditOutcome.SUCCEEDED,
                    ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> AuditEvent.of(EVENT_ID, AuditAction.USER_CREATED, null,
                    ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty()))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> AuditEvent.of(EVENT_ID, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                    ACTOR_ID, TARGET_ID, null, CORRELATION_ID, AuditPayload.empty()))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> AuditEvent.of(EVENT_ID, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                    ACTOR_ID, TARGET_ID, OCCURRED_AT, null, AuditPayload.empty()))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> AuditEvent.of(EVENT_ID, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                    ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, null))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void aMalformedStoredDigestIsRejected() {
            // Guards rehydration of a corrupt or hand-edited row.
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditEvent(EVENT_ID,
                    AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, OCCURRED_AT,
                    CORRELATION_ID, AuditPayload.empty(), "too-short"));
            assertThatIllegalArgumentException().isThrownBy(() -> new AuditEvent(EVENT_ID,
                    AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, OCCURRED_AT,
                    CORRELATION_ID, AuditPayload.empty(), null));
        }

        @Test
        void actorAndTargetMayBeAbsentForAnUnauthenticatedEvent() {
            // Forgot-password initiation is the real case: it is non-enumerating, so it
            // has no authenticated actor and must not record whether a target existed.
            AuditEvent systemEvent = AuditEvent.of(EVENT_ID, AuditAction.PASSWORD_RESET_REQUESTED,
                    AuditOutcome.SUCCEEDED, null, null, OCCURRED_AT, CORRELATION_ID, AuditPayload.empty());

            assertThat(systemEvent.actorUserId()).isNull();
            assertThat(systemEvent.targetUserId()).isNull();
        }
    }

    @Nested
    class ContentDigest {

        @Test
        void theDigestIsHexSha256() {
            assertThat(event(AuditPayload.empty()).contentDigest())
                    .hasSize(AuditEvent.DIGEST_LENGTH)
                    .matches("[0-9a-f]{64}");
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

            assertThat(event(changed).contentDigest())
                    .isNotEqualTo(event(AuditPayload.empty()).contentDigest());
        }

        @Test
        void anyChangedFieldChangesTheDigest() {
            String baseline = event(AuditPayload.empty()).contentDigest();

            assertThat(digestOf(AuditAction.USER_DISABLED, AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID,
                    OCCURRED_AT, CORRELATION_ID)).isNotEqualTo(baseline);
            assertThat(digestOf(AuditAction.USER_ROLE_CHANGED, AuditOutcome.DENIED, ACTOR_ID, TARGET_ID,
                    OCCURRED_AT, CORRELATION_ID)).isNotEqualTo(baseline);
            assertThat(digestOf(AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, TARGET_ID, TARGET_ID,
                    OCCURRED_AT, CORRELATION_ID)).isNotEqualTo(baseline);
            assertThat(digestOf(AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, ACTOR_ID, ACTOR_ID,
                    OCCURRED_AT, CORRELATION_ID)).isNotEqualTo(baseline);
            assertThat(digestOf(AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID,
                    OCCURRED_AT.plusSeconds(1), CORRELATION_ID)).isNotEqualTo(baseline);
            assertThat(digestOf(AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID,
                    OCCURRED_AT, new CorrelationId("req-2"))).isNotEqualTo(baseline);
        }

        @Test
        void anAbsentActorIsNotInterchangeableWithAPresentOne() {
            assertThat(digestOf(AuditAction.USER_ROLE_CHANGED, AuditOutcome.SUCCEEDED, null, TARGET_ID,
                    OCCURRED_AT, CORRELATION_ID))
                    .isNotEqualTo(event(AuditPayload.empty()).contentDigest());
        }

        @Test
        void theDigestExcludesTheEventIdSoARetryOfTheSameEventMatches() {
            AuditEvent other = AuditEvent.of(UUID.randomUUID(), AuditAction.USER_ROLE_CHANGED,
                    AuditOutcome.SUCCEEDED, ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID,
                    AuditPayload.empty());

            assertThat(other.contentDigest()).isEqualTo(event(AuditPayload.empty()).contentDigest());
        }

        private String digestOf(AuditAction action, AuditOutcome outcome, UUID actorId, UUID targetId,
                Instant occurredAt, CorrelationId correlationId) {
            return AuditEvent.of(EVENT_ID, action, outcome, actorId, targetId, occurredAt, correlationId,
                    AuditPayload.empty()).contentDigest();
        }
    }

    @Nested
    class ReasonCode {

        private AuditEvent withReason(String reasonCode) {
            return AuditEvent.of(EVENT_ID, AuditAction.LOGIN_FAILED, AuditOutcome.FAILED,
                    ACTOR_ID, TARGET_ID, OCCURRED_AT, CORRELATION_ID, reasonCode, AuditPayload.empty());
        }

        @Test
        void anEventWithoutAReasonCodeKeepsTheDigestItHadBeforeReasonCodesExisted() throws Exception {
            String separator = String.valueOf((char) 0x1f);
            String canonical = String.join(separator, "LOGIN_FAILED", "FAILED", ACTOR_ID.toString(),
                    TARGET_ID.toString(), OCCURRED_AT.toString(), CORRELATION_ID.value(), AuditPayload.empty().json());
            String expected = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

            assertThat(withReason(null).contentDigest()).isEqualTo(expected);
            assertThat(withReason(null).reasonCode()).isNull();
        }

        @Test
        void aReasonCodeIsPartOfTheContent() {
            assertThat(withReason("PASSWORD_INCORRECT").contentDigest())
                    .isNotEqualTo(withReason(null).contentDigest())
                    .isNotEqualTo(withReason("MFA_CODE_INCORRECT").contentDigest());
            assertThat(withReason("PASSWORD_INCORRECT").reasonCode()).isEqualTo("PASSWORD_INCORRECT");
        }

        @Test
        void aReasonCodeMustBeAnUppercaseCode() {
            assertThatIllegalArgumentException().isThrownBy(() -> withReason("wrong password"));
            assertThatIllegalArgumentException().isThrownBy(() -> withReason("X"));
        }

        @Test
        void theStoredRowCarriesTheReasonCodeBackToDelivery() {
            AuditEvent event = withReason("PAGE_CLOSED");
            AuditOutbox row = AuditOutbox.pending(event, AuditIdempotencyKey.forSessionEnd(UUID.randomUUID()),
                    OCCURRED_AT);

            assertThat(row.reasonCode()).isEqualTo("PAGE_CLOSED");
            assertThat(row.asEvent().reasonCode()).isEqualTo("PAGE_CLOSED");
            assertThat(row.asEvent().contentDigest()).isEqualTo(event.contentDigest());
            assertThat(CanonicalAuditEvent.fromUser(row.asEvent(), "SG").reasonCode()).isEqualTo("PAGE_CLOSED");
        }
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
