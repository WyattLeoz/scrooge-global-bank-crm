package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.scrooge.crm.engagementoutreach.domain.snapshot.*;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.*;
import java.time.*;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(OutputCaptureExtension.class)
class SnapshotSyncJobTest {
    private final DataSource dataSource = mock(DataSource.class);
    private final SnapshotCheckpoints checkpoints = mock(SnapshotCheckpoints.class);
    private final SnapshotPublisher publisher = mock(SnapshotPublisher.class);
    private final SnapshotFeed feed = mock(SnapshotFeed.class);
    private final IntegrationProperties integration = mock(IntegrationProperties.class);
    private final Instant now = Instant.parse("2026-10-31T00:00:00Z");

    private SnapshotSyncJob job() {
        when(checkpoints.jdbc()).thenReturn(mock(JdbcTemplate.class));
        when(integration.legalEntityId()).thenReturn("sg");
        when(integration.clientId()).thenReturn("synthetic-machine");
        return new SnapshotSyncJob(dataSource, checkpoints, publisher, () -> feed,
                new ModeProperties(OutreachMode.INTEGRATED), new SnapshotSyncProperties(true),
                integration, new BusinessCalendar(Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.UTC),
                new SimpleMeterRegistry());
    }

    private void allowLock() throws SQLException {
        var connection = mock(Connection.class);
        var statement = mock(PreparedStatement.class);
        var row = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(connection.isValid(1)).thenReturn(true);
        when(statement.executeQuery()).thenReturn(row);
        when(row.next()).thenReturn(true);
        when(row.getBoolean(1)).thenReturn(true);
    }

    @Test void databaseFailureIsDiagnosableWithoutLoggingItsMessageOrCause(CapturedOutput output) throws Exception {
        when(dataSource.getConnection()).thenThrow(new SQLException("password=DO_NOT_LOG client=PRIVATE_FACT"));
        var job = job();
        try {
            assertThat(job.runOnce()).isEqualTo("UNAVAILABLE");
        } finally { job.close(); }
        assertThat(output.getAll()).contains("Outreach snapshot sync diagnostic=", "stage=CONNECT outcome=UNAVAILABLE")
                .doesNotContain("DO_NOT_LOG", "PRIVATE_FACT", "SQLException");
        verifyNoInteractions(feed, publisher);
    }

    @Test void localStateFailureIsDistinguishedFromSourceAuthorization(CapturedOutput output) throws Exception {
        allowLock();
        doThrow(new SnapshotFault(SnapshotFault.Kind.LOCAL_STATE)).when(checkpoints)
                .requireLocal("sg", "synthetic-machine");
        var job = job();
        try {
            assertThat(job.runOnce()).isEqualTo("LOCAL_STATE");
        } finally { job.close(); }
        assertThat(output.getAll()).contains("stage=LOCAL_CHECK outcome=LOCAL_STATE");
        verifyNoInteractions(feed, publisher);
    }

    @Test void captureAuthorizationFailureIdentifiesStageWithoutPublishing(CapturedOutput output) throws Exception {
        allowLock();
        var job = job();
        when(checkpoints.jdbc().queryForObject(anyString(), eq(Integer.class))).thenReturn(0);
        when(checkpoints.jdbc().queryForList(anyString(), eq(OffsetDateTime.class))).thenReturn(List.of());
        var run = new SnapshotCheckpoints.Run(UUID.randomUUID(), UUID.randomUUID(), "sg",
                "synthetic-machine", "CREATE", null, null, null, 0);
        when(checkpoints.startOrResume("sg", "synthetic-machine", now)).thenReturn(run);
        when(feed.capture(run.key())).thenThrow(new SnapshotFault(SnapshotFault.Kind.AUTHORIZATION));
        try {
            assertThat(job.runOnce()).isEqualTo("AUTHORIZATION");
        } finally { job.close(); }
        assertThat(output.getAll()).contains("stage=CAPTURE outcome=AUTHORIZATION");
        verifyNoInteractions(publisher);
        verify(checkpoints, never()).reject(any(), any(), any());
    }

    @Test void successfulPublicationIsVisibleWithoutLoggingSourceFacts(CapturedOutput output) throws Exception {
        allowLock();
        var job = job();
        when(checkpoints.jdbc().queryForObject(anyString(), eq(Integer.class))).thenReturn(1);
        when(checkpoints.jdbc().queryForList(anyString(), eq(OffsetDateTime.class))).thenReturn(List.of());
        var manifest = new SnapshotFeed.Manifest(1, UUID.randomUUID(), "sg", now, now.plusSeconds(86400), 0);
        var run = new SnapshotCheckpoints.Run(UUID.randomUUID(), UUID.randomUUID(), "sg",
                "synthetic-machine", "READY", manifest, null, null, 0);
        when(checkpoints.startOrResume("sg", "synthetic-machine", now)).thenReturn(run);
        when(publisher.publish(run.id())).thenReturn(true);
        try {
            assertThat(job.runOnce()).isEqualTo("PUBLISHED");
        } finally { job.close(); }
        assertThat(output.getAll()).contains("stage=PUBLISH outcome=PUBLISHED")
                .doesNotContain("synthetic-machine", manifest.snapshotId().toString(), run.id().toString());
        verifyNoInteractions(feed);
    }
}
