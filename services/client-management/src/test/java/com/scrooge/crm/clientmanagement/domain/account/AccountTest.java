package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountTest {

    private static final Instant NOW = Instant.parse("2026-10-08T00:00:00Z");

    @Test
    void preservesIdentifierAndLifecycleStateFromSource() {
        UUID accountId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        Account account = new Account(
            accountId, clientId, "SG-TEST-ENTITY", "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("12.3400"), "SGD", "SG-01", NOW
        );

        assertThat(account.accountId()).isEqualTo(accountId);
        assertThat(account.clientId()).isEqualTo(clientId);
        assertThat(account.legalEntityId()).isEqualTo("SG-TEST-ENTITY");
        assertThat(account.createdAt()).isEqualTo(NOW);
        assertThat(account.deletedAt()).isNull();
        assertThat(account.isDeleted()).isFalse();
        assertThat(account.recordVersion()).isZero();
    }

    @Test
    void softDeletionIsATombstoneNotAPhysicalDelete() {
        Account account = account();
        Instant deletedAt = NOW.plusSeconds(60);

        account.delete(deletedAt);

        assertThat(account.deletedAt()).isEqualTo(deletedAt);
        assertThat(account.isDeleted()).isTrue();
        assertThat(account.accountId()).isNotNull();
        assertThat(account.clientId()).isNotNull();
    }

    @Test
    void repeatedSoftDeletionPreservesTheFirstTombstone() {
        Account account = account();
        Instant firstDeletedAt = NOW.plusSeconds(60);
        account.delete(firstDeletedAt);

        account.delete(NOW.plusSeconds(120));

        assertThat(account.deletedAt()).isEqualTo(firstDeletedAt);
    }

    @Test
    void rejectsMissingIdentifiersAndTimestamps() {
        assertThatThrownBy(() -> new Account(null, UUID.randomUUID(), "SG-TEST-ENTITY", "Savings", "Active",
            LocalDate.now(), BigDecimal.ZERO, "SGD", "SG-01", NOW))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("identifier");
        assertThatThrownBy(() -> new Account(UUID.randomUUID(), UUID.randomUUID(), " ", "Savings", "Active",
            LocalDate.now(), BigDecimal.ZERO, "SGD", "SG-01", NOW))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("legal entity");
        assertThatThrownBy(() -> new Account(UUID.randomUUID(), UUID.randomUUID(), "SG-TEST-ENTITY", "Savings",
            "Active", LocalDate.now(), BigDecimal.ZERO, "SGD", "SG-01", null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("timestamp");
    }

    @Test
    void takesEveryListedTypeAndStatus() {
        for (AccountType type : AccountType.values()) {
            for (AccountStatus status : AccountStatus.values()) {
                Account account = new Account(UUID.randomUUID(), UUID.randomUUID(), "SG-TEST-ENTITY", type.label(),
                    status.label(), LocalDate.parse("2026-09-12"), BigDecimal.ZERO, "SGD", "SG-01", NOW);
                assertThat(account.accountType()).isEqualTo(type.label());
                assertThat(account.accountStatus()).isEqualTo(status.label());
            }
        }
    }

    @Test
    void refusesAnUnknownTypeOrStatus() {
        assertThatThrownBy(() -> new Account(UUID.randomUUID(), UUID.randomUUID(), "SG-TEST-ENTITY", "Current",
            "Active", LocalDate.now(), BigDecimal.ZERO, "SGD", "SG-01", NOW))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("account type must be one of [Savings, Checking, Business]");
        assertThatThrownBy(() -> new Account(UUID.randomUUID(), UUID.randomUUID(), "SG-TEST-ENTITY", "Savings",
            "ACTIVE", LocalDate.now(), BigDecimal.ZERO, "SGD", "SG-01", NOW))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("account status must be one of [Active, Inactive, Pending]");
        assertThatThrownBy(() -> new Account(UUID.randomUUID(), UUID.randomUUID(), "SG-TEST-ENTITY", null,
            "Active", LocalDate.now(), BigDecimal.ZERO, "SGD", "SG-01", NOW))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theApiPatternsMatchTheLists() {
        assertThat(String.join("|", AccountType.labels())).isEqualTo(AccountType.LABEL_PATTERN);
        assertThat(String.join("|", AccountStatus.labels())).isEqualTo(AccountStatus.LABEL_PATTERN);
    }

    private Account account() {
        return new Account(
            UUID.randomUUID(), UUID.randomUUID(), "SG-TEST-ENTITY", "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("12.3400"), "SGD", "SG-01", NOW
        );
    }
}
