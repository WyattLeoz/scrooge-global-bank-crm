package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationOutboxTest {

    private static final UUID REQUEST_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant NOW = Instant.parse("2026-09-15T12:00:00Z");

    @Test
    void aCodeNotificationIsImmediatelyDispatchableAndCanBeSupersededBeforeDelivery() {
        NotificationOutbox notification = NotificationOutbox.pending(
                NotificationType.EMAIL_CHANGE_CODE, REQUEST_ID, NotificationKey.codeFor(REQUEST_ID, NOW), NOW);

        assertThat(notification.status()).isEqualTo(NotificationStatus.PENDING);
        assertThat(notification.attemptCount()).isZero();
        assertThat(notification.nextAttemptAt()).isEqualTo(NOW);

        notification.claim("dispatcher-1", NOW);
        notification.supersede("REQUEST_EXPIRED", NOW.plusSeconds(1));

        assertThat(notification.status()).isEqualTo(NotificationStatus.SUPERSEDED);
        assertThat(notification.completedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(notification.claimedAt()).isNull();
        assertThat(notification.claimedBy()).isNull();
    }

    @Test
    void aTransientDeliveryFailureReleasesTheClaimForItsScheduledRetry() {
        NotificationOutbox notification = NotificationOutbox.pending(
                NotificationType.EMAIL_CHANGE_CODE, REQUEST_ID, NotificationKey.codeFor(REQUEST_ID, NOW), NOW);
        notification.claim("dispatcher-1", NOW);

        notification.retryAt(NOW.plusSeconds(30), "PROVIDER_UNAVAILABLE");

        assertThat(notification.status()).isEqualTo(NotificationStatus.PENDING);
        assertThat(notification.nextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(notification.claimedBy()).isNull();
    }
}
