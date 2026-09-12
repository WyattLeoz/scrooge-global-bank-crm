package com.scrooge.crm.usermanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditIdempotencyKeyTest {

    @Test
    void blankOrOverlongValuesAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new AuditIdempotencyKey(" "));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new AuditIdempotencyKey("x".repeat(AuditIdempotencyKey.MAX_LENGTH + 1)));
    }

    @Test
    void theSameRequestReplayedProducesTheSameKey() {
        // This is what stops a client retry from appending a second audit record.
        AuditIdempotencyKey first = AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1");
        AuditIdempotencyKey again = AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1");

        assertThat(first).isEqualTo(again);
    }

    @Test
    void differentActionsWithinOneRequestStayDistinct() {
        assertThat(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1"))
                .isNotEqualTo(AuditIdempotencyKey.forRequest(AuditAction.USER_DISABLED, "request-1"));
    }

    @Test
    void differentRequestsStayDistinct() {
        assertThat(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1"))
                .isNotEqualTo(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-2"));
    }

    @Test
    void anOverlongCallerKeyStillFitsTheColumn() {
        AuditIdempotencyKey key =
                AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_REQUESTED, "x".repeat(1024));

        assertThat(key.value().length()).isLessThanOrEqualTo(AuditIdempotencyKey.MAX_LENGTH);
    }

    @Test
    void aBlankCallerRequestKeyIsRejected() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, " "));
    }

    @Test
    void anEventScopedKeyIsUniquePerEvent() {
        UUID eventId = UUID.randomUUID();

        assertThat(AuditIdempotencyKey.forEvent(AuditAction.LOGIN_SUCCEEDED, eventId))
                .isEqualTo(AuditIdempotencyKey.forEvent(AuditAction.LOGIN_SUCCEEDED, eventId));
        assertThat(AuditIdempotencyKey.forEvent(AuditAction.LOGIN_SUCCEEDED, eventId))
                .isNotEqualTo(AuditIdempotencyKey.forEvent(AuditAction.LOGIN_SUCCEEDED, UUID.randomUUID()));
    }
}
