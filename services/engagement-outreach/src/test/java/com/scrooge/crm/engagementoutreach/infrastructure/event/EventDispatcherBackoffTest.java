package com.scrooge.crm.engagementoutreach.infrastructure.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.infrastructure.config.EventsProperties;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class EventDispatcherBackoffTest {

    private final EventDispatcher dispatcher = new EventDispatcher(null, null, null, List.of(),
            new EventsProperties(true, 50, 10, Duration.ofSeconds(60), Duration.ofSeconds(10), Duration.ofMinutes(5), 1),
            null);

    @AfterEach
    void stop() {
        dispatcher.stop();
    }

    @Test
    void doublesFromTwoSecondsWithUpToASecondOfJitter() {
        assertThat(dispatcher.backoff(1)).isBetween(Duration.ofSeconds(2), Duration.ofMillis(2999));
        assertThat(dispatcher.backoff(3)).isBetween(Duration.ofSeconds(8), Duration.ofMillis(8999));
    }

    @Test
    void isCappedAtFiveMinutes() {
        assertThat(dispatcher.backoff(9)).isBetween(Duration.ofMinutes(5), Duration.ofMinutes(5).plusMillis(999));
        assertThat(dispatcher.backoff(60)).isBetween(Duration.ofMinutes(5), Duration.ofMinutes(5).plusMillis(999));
    }
}
