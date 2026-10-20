package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStorePort;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.audit.PermanentAuditDeliveryException;
import com.scrooge.crm.clientmanagement.infrastructure.config.AuditDispatcherProperties;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditOutboxDispatcher.OutboxAuditRow;
import com.scrooge.crm.clientmanagement.infrastructure.dispatch.AuditOutboxDispatcher.OutboxAuthAuditRow;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class AuditOutboxDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuditStorePort auditStore = mock(AuditStorePort.class);
    private final AuditDispatcherProperties properties = new AuditDispatcherProperties(3, 1000, 50);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private AuditOutboxDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new AuditOutboxDispatcher(jdbc, auditStore, properties, clock, meterRegistry);
    }

    @Test
    void dispatchPendingAuditEvents_successfulDelivery_updatesStateToDelivered() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = sampleAuditEvent(eventId);
        OutboxAuditRow row = new OutboxAuditRow(eventId, 0, event);

        when(jdbc.query(contains("FROM audit_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(row));

        int processed = dispatcher.dispatchPendingAuditEvents();

        assertThat(processed).isEqualTo(1);
        verify(auditStore).store(event);
        verify(jdbc).update(
            contains("SET delivery_state = 'DELIVERED'"),
            eq(Timestamp.from(NOW)),
            eq(Timestamp.from(NOW)),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.audit.dispatch.success").count()).isEqualTo(1.0);
    }

    @Test
    void dispatchPendingAuditEvents_transientFailure_incrementsAttemptsAndCalculatesExponentialBackoff() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = sampleAuditEvent(eventId);
        OutboxAuditRow row = new OutboxAuditRow(eventId, 0, event);

        when(jdbc.query(contains("FROM audit_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(row));
        doThrow(new AuditStoreException("Transient connection timeout"))
            .when(auditStore).store(any(AuditEvent.class));

        int processed = dispatcher.dispatchPendingAuditEvents();

        assertThat(processed).isEqualTo(1);
        // attempt 1 backoff: 1000 * 2^0 = 1000ms
        Instant expectedAvailable = NOW.plusMillis(1000);
        verify(jdbc).update(
            contains("SET delivery_state = 'PENDING'"),
            eq(Timestamp.from(expectedAvailable)),
            eq(Timestamp.from(NOW)),
            eq(1),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.audit.dispatch.failure").count()).isEqualTo(1.0);
    }

    @Test
    void dispatchPendingAuditEvents_permanentFailure_transitionsToFailed() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = sampleAuditEvent(eventId);
        // Attempt count is 2, next attempt will be 3 which meets maxDeliveryAttempts (3)
        OutboxAuditRow row = new OutboxAuditRow(eventId, 2, event);

        when(jdbc.query(contains("FROM audit_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(row));
        doThrow(new AuditStoreException("Shared audit owner unavailable"))
            .when(auditStore).store(any(AuditEvent.class));

        int processed = dispatcher.dispatchPendingAuditEvents();

        assertThat(processed).isEqualTo(1);
        verify(jdbc).update(
            contains("SET delivery_state = 'FAILED'"),
            eq(Timestamp.from(NOW)),
            eq(3),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.audit.dispatch.failed_permanent").count()).isEqualTo(1.0);
    }

    @Test
    void dispatchPendingAuditEvents_integrityConflict_failsOnFirstAttemptWithoutRetry() {
        UUID eventId = UUID.randomUUID();
        AuditEvent event = sampleAuditEvent(eventId);
        OutboxAuditRow row = new OutboxAuditRow(eventId, 0, event);

        when(jdbc.query(contains("FROM audit_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(row));
        doThrow(new PermanentAuditDeliveryException("INTEGRITY_CONFLICT", "conflict"))
            .when(auditStore).store(any(AuditEvent.class));

        dispatcher.dispatchPendingAuditEvents();

        verify(jdbc).update(
            contains("SET delivery_state = 'FAILED'"),
            eq(Timestamp.from(NOW)),
            eq(1),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.audit.dispatch.terminal", "category", "INTEGRITY_CONFLICT").count())
            .isEqualTo(1.0);
        assertThat(meterRegistry.counter("crm.audit.dispatch.failure").count()).isZero();
    }

    @Test
    void dispatchPendingAuthorizationAuditEvents_permanentRejection_failsOnFirstAttempt() {
        UUID eventId = UUID.randomUUID();
        OutboxAuthAuditRow row = new OutboxAuthAuditRow(eventId, 0, sampleAuthEvent(eventId));

        when(jdbc.query(contains("FROM authorization_audit_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(row));
        doThrow(new PermanentAuditDeliveryException("PERMANENT_REJECTION", "rejected"))
            .when(auditStore).store(any(AuthorizationAuditEvent.class));

        dispatcher.dispatchPendingAuthorizationAuditEvents();

        verify(jdbc).update(
            contains("SET delivery_state = 'FAILED'"),
            eq(Timestamp.from(NOW)),
            eq(1),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.audit.dispatch.terminal", "category", "PERMANENT_REJECTION").count())
            .isEqualTo(1.0);
    }

    @Test
    void dispatchPendingAuthorizationAuditEvents_successfulDelivery() {
        UUID eventId = UUID.randomUUID();
        AuthorizationAuditEvent authEvent = sampleAuthEvent(eventId);
        OutboxAuthAuditRow row = new OutboxAuthAuditRow(eventId, 0, authEvent);

        when(jdbc.query(contains("FROM authorization_audit_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(row));

        int processed = dispatcher.dispatchPendingAuthorizationAuditEvents();

        assertThat(processed).isEqualTo(1);
        verify(auditStore).store(authEvent);
        verify(jdbc).update(
            contains("UPDATE authorization_audit_outbox"),
            eq(Timestamp.from(NOW)),
            eq(Timestamp.from(NOW)),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.audit.dispatch.success").count()).isEqualTo(1.0);
    }

    @Test
    void dispatchPendingAuthorizationAuditEvents_permanentFailure_transitionsToFailed() {
        UUID eventId = UUID.randomUUID();
        AuthorizationAuditEvent authEvent = sampleAuthEvent(eventId);
        OutboxAuthAuditRow row = new OutboxAuthAuditRow(eventId, 2, authEvent);

        when(jdbc.query(contains("FROM authorization_audit_outbox"), any(RowMapper.class), any(Timestamp.class), anyInt()))
            .thenReturn(List.of(row));
        doThrow(new AuditStoreException("Permanent auth store error"))
            .when(auditStore).store(any(AuthorizationAuditEvent.class));

        int processed = dispatcher.dispatchPendingAuthorizationAuditEvents();

        assertThat(processed).isEqualTo(1);
        verify(jdbc).update(
            contains("SET delivery_state = 'FAILED'"),
            eq(Timestamp.from(NOW)),
            eq(3),
            eq(eventId)
        );
        assertThat(meterRegistry.counter("crm.audit.dispatch.failed_permanent").count()).isEqualTo(1.0);
    }

    @Test
    void redriveFailedAuditEvents_updatesFailedRowsToPending() {
        when(jdbc.update(contains("UPDATE audit_outbox"), any(Timestamp.class)))
            .thenReturn(3);

        int count = dispatcher.redriveFailedAuditEvents();

        assertThat(count).isEqualTo(3);
        assertThat(meterRegistry.counter("crm.audit.dispatch.redrive").count()).isEqualTo(3.0);
    }

    @Test
    void redriveAuditEvent_specificEvent_returnsTrueWhenUpdated() {
        UUID eventId = UUID.randomUUID();
        when(jdbc.update(contains("UPDATE audit_outbox"), any(Timestamp.class), eq(eventId)))
            .thenReturn(1);

        boolean updated = dispatcher.redriveAuditEvent(eventId);

        assertThat(updated).isTrue();
        assertThat(meterRegistry.counter("crm.audit.dispatch.redrive").count()).isEqualTo(1.0);
    }

    @Test
    void redriveFailedAuthorizationAuditEvents_updatesFailedAuthRowsToPending() {
        when(jdbc.update(contains("UPDATE authorization_audit_outbox"), any(Timestamp.class)))
            .thenReturn(2);

        int count = dispatcher.redriveFailedAuthorizationAuditEvents();

        assertThat(count).isEqualTo(2);
        assertThat(meterRegistry.counter("crm.audit.dispatch.redrive").count()).isEqualTo(2.0);
    }

    private AuditEvent sampleAuditEvent(UUID eventId) {
        return new AuditEvent(
            eventId,
            "dedup-" + eventId,
            "corr-" + eventId,
            "SG-TEST-ENTITY",
            "agent-1",
            UUID.randomUUID(),
            AuditAction.CREATE,
            AuditOutcome.SUCCESS,
            NOW,
            new EncryptedPayload("key-1", "test-bytes".getBytes(StandardCharsets.UTF_8))
        );
    }

    private AuthorizationAuditEvent sampleAuthEvent(UUID eventId) {
        return new AuthorizationAuditEvent(
            eventId,
            "dedup-auth-" + eventId,
            "corr-auth-" + eventId,
            "SG-TEST-ENTITY",
            "agent-ref-1",
            AuthorizationAuditOutcome.DENIED,
            "USER_INACTIVE",
            NOW
        );
    }
}
