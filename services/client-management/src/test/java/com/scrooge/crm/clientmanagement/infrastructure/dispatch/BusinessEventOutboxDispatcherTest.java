package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventDeliveryPort;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutboxRepository;
import com.scrooge.crm.clientmanagement.infrastructure.config.BusinessEventProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BusinessEventOutboxDispatcherTest {
    private static final Instant NOW = Instant.parse("2026-10-11T00:00:00Z");

    @Test
    void deliversPendingEventAndMarksItDelivered() {
        var repository = mock(BusinessEventOutboxRepository.class);
        var delivery = mock(BusinessEventDeliveryPort.class);
        var event = event();
        when(repository.lockPendingBatch(NOW, 10))
            .thenReturn(List.of(event));
        var dispatcher = new BusinessEventOutboxDispatcher(repository, delivery, properties(),
            Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(dispatcher.dispatchPending()).isEqualTo(1);
        assertThat(event.deliveryState()).isEqualTo("DELIVERED");
        assertThat(event.attemptCount()).isEqualTo(1);
    }

    @Test
    void exhaustsRetriesIntoTerminalFailure() {
        var repository = mock(BusinessEventOutboxRepository.class);
        var delivery = mock(BusinessEventDeliveryPort.class);
        var event = event();
        doThrow(new IllegalStateException("unavailable")).when(delivery).deliver(event);
        var dispatcher = new BusinessEventOutboxDispatcher(repository, delivery,
            new BusinessEventProperties("bus", "source", "ap-southeast-1", null, 1,
                Duration.ofSeconds(1), 10), Clock.fixed(NOW, ZoneOffset.UTC));
        when(repository.lockPendingBatch(NOW, 10))
            .thenReturn(List.of(event));

        dispatcher.dispatchPending();

        assertThat(event.deliveryState()).isEqualTo("FAILED");
    }

    @Test
    void transientFailureBacksOffForAutomaticRetry() {
        var repository = mock(BusinessEventOutboxRepository.class);
        var delivery = mock(BusinessEventDeliveryPort.class);
        var event = event();
        doThrow(new IllegalStateException("unavailable")).when(delivery).deliver(event);
        var dispatcher = new BusinessEventOutboxDispatcher(repository, delivery, properties(),
            Clock.fixed(NOW, ZoneOffset.UTC));
        when(repository.lockPendingBatch(NOW, 10))
            .thenReturn(List.of(event));

        dispatcher.dispatchPending();

        assertThat(event.deliveryState()).isEqualTo("PENDING");
        assertThat(event.availableAt()).isEqualTo(NOW.plusSeconds(1));

    }

    private static BusinessEventOutbox event() {
        return new BusinessEventOutbox("TransactionsImported", "ImportRun", UUID.randomUUID(), "SG",
            "{\"processedCount\":1}", "dedup-1", NOW);
    }

    private static BusinessEventProperties properties() {
        return new BusinessEventProperties("bus", "source", "ap-southeast-1", null, 3,
            Duration.ofSeconds(1), 10);
    }
}
