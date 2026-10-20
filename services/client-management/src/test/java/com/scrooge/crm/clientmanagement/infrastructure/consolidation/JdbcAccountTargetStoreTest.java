package com.scrooge.crm.clientmanagement.infrastructure.consolidation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.audit.AccountAuditOutbox;
import com.scrooge.crm.clientmanagement.domain.migration.AccountMigrationConflictException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class JdbcAccountTargetStoreTest {

    @Test
    void zeroAffectedRowsFromOnConflictDoNothingIsReportedAsAConflict() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        JdbcAccountTargetStore store = new JdbcAccountTargetStore(jdbc);
        UUID eventId = UUID.randomUUID();
        AccountAuditOutbox outbox = new AccountAuditOutbox(
            eventId, "op-1", "corr-1", "actor-1", UUID.randomUUID(), UUID.randomUUID(),
            "ACCOUNT_CREATED", "SUCCEEDED", Instant.parse("2026-10-12T00:00:00Z"));

        assertThatThrownBy(() -> store.insertAuditOutbox(outbox))
            .isInstanceOf(AccountMigrationConflictException.class)
            .satisfies(exception -> org.assertj.core.api.Assertions.assertThat(
                ((AccountMigrationConflictException) exception).identifier()).isEqualTo(eventId.toString()));
    }
}
