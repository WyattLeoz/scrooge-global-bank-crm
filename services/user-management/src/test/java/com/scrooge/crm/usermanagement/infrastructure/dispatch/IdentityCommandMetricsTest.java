package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The backlog gauges an operator alerts on, read from a mocked repository. */
class IdentityCommandMetricsTest {

    private static final IdentityCommandPolicy POLICY = new IdentityCommandPolicy(
            10, Duration.ofSeconds(30), Duration.ofMinutes(15), 5, Duration.ofMinutes(2));

    private final IdentityCommandOutboxRepository outbox = mock(IdentityCommandOutboxRepository.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void pendingFailedAndOverdueCommandsAreGaugedFromTheirCurrentCounts() {
        when(outbox.countByStatus(IdentityCommandStatus.PENDING)).thenReturn(4L);
        when(outbox.countByStatus(IdentityCommandStatus.FAILED)).thenReturn(1L);
        when(outbox.countPendingWithAttemptsAtLeast(5)).thenReturn(2L);

        new IdentityCommandMetrics(outbox, POLICY).bindTo(registry);

        assertThat(registry.get("crm.identity.commands").tag("status", "PENDING").gauge().value()).isEqualTo(4.0);
        assertThat(registry.get("crm.identity.commands").tag("status", "FAILED").gauge().value()).isEqualTo(1.0);
        // Overdue is judged by the configured alert threshold, not a second hard-coded number.
        assertThat(registry.get("crm.identity.commands.overdue").gauge().value()).isEqualTo(2.0);
    }
}
