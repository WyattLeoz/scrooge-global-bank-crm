package com.scrooge.crm.clientmanagement.infrastructure.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.scrooge.crm.clientmanagement.domain.migration.AccountAuditSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationDatasetSummary;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationManifest;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationSource;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrator;
import com.scrooge.crm.clientmanagement.domain.migration.AccountNotificationSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountReservationSourceRow;
import com.scrooge.crm.clientmanagement.domain.migration.AccountSourceRow;
import com.scrooge.crm.clientmanagement.infrastructure.consolidation.AccountMigrationSourceFactory;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Unit proof for the cutover command seam: it opens exactly one read-only snapshot, delegates to the
 * migrator, and emits a manifest log line with counts/digests but no account or client identifier.
 */
class AccountMigrationCommandTest {

    private static final UUID ACCOUNT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CLIENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Test
    void opensTheSnapshotDelegatesToTheMigratorAndLogsAPayloadFreeManifest() throws Exception {
        var source = new FakeSource();
        var factory = mock(AccountMigrationSourceFactory.class);
        when(factory.open()).thenReturn(source);
        var migrator = mock(AccountMigrator.class);
        when(migrator.migrate(any())).thenReturn(new AccountMigrationManifest(
            "ACCOUNT-MANAGEMENT", "SG-TEST-ENTITY", Instant.parse("2026-10-11T00:00:00Z"),
            new AccountMigrationDatasetSummary(1, 1, 0, "a".repeat(64)),
            new AccountMigrationDatasetSummary(0, 0, 0, "b".repeat(64)),
            new AccountMigrationDatasetSummary(0, 0, 0, "c".repeat(64)),
            new AccountMigrationDatasetSummary(0, 0, 0, "d".repeat(64))));
        var context = mock(ConfigurableApplicationContext.class);
        var command = new AccountMigrationCommand(factory, migrator, context);

        Logger logger = (Logger) LoggerFactory.getLogger(AccountMigrationCommand.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            command.run(mock(org.springframework.boot.ApplicationArguments.class));
        } finally {
            logger.detachAppender(appender);
        }

        verify(factory).open();
        verify(migrator).migrate(source);
        verify(context).close();
        assertThat(appender.list).hasSize(1);
        String line = appender.list.get(0).getFormattedMessage();
        assertThat(line).contains("\"accounts\"", "\"aggregateDigest\"").doesNotContain(ACCOUNT_ID.toString())
            .doesNotContain(CLIENT_ID.toString());
    }

    @Test
    void propagatesTheConflictIdentifierFromTheMigrator() {
        var factory = mock(AccountMigrationSourceFactory.class);
        when(factory.open()).thenReturn(new FakeSource());
        var migrator = mock(AccountMigrator.class);
        when(migrator.migrate(any())).thenThrow(
            new com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException(
                ACCOUNT_ID.toString(), "conflict"));
        var context = mock(ConfigurableApplicationContext.class);
        var command = new AccountMigrationCommand(factory, migrator, context);

        assertThatThrownBy(() -> command.run(mock(org.springframework.boot.ApplicationArguments.class)))
            .isInstanceOf(com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException.class)
            .satisfies(exception -> assertThat(
                ((com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException) exception).identifier())
                .isEqualTo(ACCOUNT_ID.toString()));
        verify(context).close();
    }

    private static final class FakeSource implements AccountMigrationSource {

        @Override
        public String sourceSystem() {
            return "ACCOUNT-MANAGEMENT";
        }

        @Override
        public String legalEntityId() {
            return "SG-TEST-ENTITY";
        }

        @Override
        public List<AccountSourceRow> accounts() {
            return List.of(new AccountSourceRow("ACCOUNT-MANAGEMENT", "SG-TEST-ENTITY", ACCOUNT_ID, CLIENT_ID,
                "Savings", "Active", LocalDate.parse("2026-09-12"), new BigDecimal("10.0000"), "SGD", "SG-01",
                Instant.parse("2026-09-12T00:00:00Z"), null, 0));
        }

        @Override
        public List<AccountAuditSourceRow> auditOutbox() {
            return List.of();
        }

        @Override
        public List<AccountReservationSourceRow> reservationOutbox() {
            return List.of();
        }

        @Override
        public List<AccountNotificationSourceRow> notificationOutbox() {
            return List.of();
        }

        @Override
        public void close() {
        }
    }
}
