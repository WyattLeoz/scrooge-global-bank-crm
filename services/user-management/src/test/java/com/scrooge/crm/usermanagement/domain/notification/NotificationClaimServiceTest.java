package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationClaimServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T12:00:00Z");

    @Test
    void transientFailuresUseCappedExponentialBackoff() {
        NotificationOutboxRepository outbox = mock(NotificationOutboxRepository.class);
        NotificationOutbox notification = NotificationOutbox.pending(NotificationType.EMAIL_CHANGE_CODE, UUID.randomUUID(),
                new NotificationKey("notification-key"), NOW);
        notification.claim("first", NOW);
        when(outbox.findByIdForUpdate(notification.id())).thenReturn(Optional.of(notification));
        NotificationClaimService claims = new NotificationClaimService(outbox, Clock.fixed(NOW, ZoneOffset.UTC));

        claims.settle(notification.id(), "first", NotificationResult.transientFailure("PROVIDER_UNAVAILABLE"));
        assertThat(notification.nextAttemptAt()).isEqualTo(NOW.plusSeconds(30));

        notification.claim("second", NOW.plusSeconds(30));
        claims.settle(notification.id(), "second", NotificationResult.transientFailure("PROVIDER_UNAVAILABLE"));
        assertThat(notification.nextAttemptAt()).isEqualTo(NOW.plusSeconds(60));
    }
}
