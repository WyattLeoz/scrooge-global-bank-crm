package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The single source of the local fixture set. Both the fixture manifest (reported to the browser)
 * and the seeder (which inserts the rows) read from here, so the reported identifiers can never
 * drift from the seeded ones.
 *
 * <p>The client and account identifiers match the bank files in {@code demo/transaction-scenarios/}
 * so the import resolves ownership against seeded records. Seeded transactions use a distinct source
 * system so they do not collide with the simulator's import idempotency key.
 */
public final class LocalFixtures {

    public static final UUID ASSIGNED_CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    public static final UUID UNVERIFIED_CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111112");
    public static final UUID UNASSIGNED_CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111113");
    public static final UUID OTHER_ENTITY_CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111114");
    public static final UUID DELETED_CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111115");
    public static final UUID ACTIVE_ACCOUNT = UUID.fromString("22222222-2222-4222-8222-222222222222");
    public static final UUID PENDING_ACCOUNT = UUID.fromString("22222222-2222-4222-8222-222222222223");
    public static final UUID DEPOSIT_TRANSACTION = UUID.fromString("33333333-3333-4333-8333-333333333331");
    public static final UUID WITHDRAWAL_TRANSACTION = UUID.fromString("33333333-3333-4333-8333-333333333332");

    static final String ASSIGNED_AGENT = "00000000-0000-0000-0000-0000000000a1";
    static final String OTHER_AGENT = "00000000-0000-0000-0000-0000000000a2";
    static final String OTHER_ENTITY_AGENT = "00000000-0000-0000-0000-0000000000a3";
    static final String SEED_SOURCE_SYSTEM = "LOCAL-SEED";

    private static final Instant CREATED = Instant.parse("2026-09-12T00:00:00Z");
    private static final Instant UPDATED = Instant.parse("2026-09-13T00:00:00Z");
    private static final Instant VERIFIED_AT = Instant.parse("2026-09-13T00:00:00Z");

    private LocalFixtures() {
    }

    public record ClientFixture(
        String label,
        String detail,
        UUID clientId,
        String firstName,
        String lastName,
        LocalDate dateOfBirth,
        String gender,
        String email,
        String phone,
        String address,
        String city,
        String state,
        String country,
        String postalCode,
        String owningAgentId,
        String lifecycle,
        String verificationStatus,
        String verifiedBy,
        Instant verifiedAt,
        Long verifiedProfileVersion,
        Instant deletedAt,
        Instant createdAt,
        Instant updatedAt
    ) {
    }

    public record AccountFixture(
        String label,
        String detail,
        UUID accountId,
        UUID clientId,
        String accountType,
        String accountStatus,
        LocalDate openingDate,
        BigDecimal initialDeposit,
        String currency,
        String branchId,
        Instant createdAt
    ) {
    }

    public record TransactionFixture(
        String label,
        String detail,
        UUID transactionId,
        String bankTransactionId,
        UUID clientId,
        UUID accountId,
        String type,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        String status,
        Instant sourceUpdatedAt,
        Instant importedAt
    ) {
    }

    public static List<ClientFixture> clients(String legalEntityId) {
        return List.of(
            active("Assigned, verified client", "ACTIVE/APPROVED, owned by the active agent",
                ASSIGNED_CLIENT, "Jane", "Tan", ASSIGNED_AGENT, "jane.tan@example.com", "+6581234567"),
            new ClientFixture("Assigned, unverified client", "INACTIVE/UNVERIFIED",
                UNVERIFIED_CLIENT, "Bala", "Kumar", LocalDate.of(1988, 4, 4), "MALE",
                "bala.kumar@example.com", "+6581234568", "20 Anson Road", "Singapore", "Singapore", "Singapore",
                "079912", ASSIGNED_AGENT, "INACTIVE", "UNVERIFIED", null, null, null, null, CREATED, UPDATED),
            active("Unassigned, verified client", "ACTIVE/APPROVED, owned by another agent",
                UNASSIGNED_CLIENT, "Chen", "Wei", OTHER_AGENT, "chen.wei@example.com", "+6581234569"),
            active("Other-entity client", "Owned by an agent of a different deployment entity",
                OTHER_ENTITY_CLIENT, "Divya", "Rao", OTHER_ENTITY_AGENT, "divya.rao@example.com", "+6581234570"),
            new ClientFixture("Deleted client", "Soft-deleted",
                DELETED_CLIENT, "Elena", "Ng", LocalDate.of(1992, 12, 12), "FEMALE",
                "elena.ng@example.com", "+6581234571", "30 Raffles Place", "Singapore", "Singapore", "Singapore",
                "048622", ASSIGNED_AGENT, "DELETED", "UNVERIFIED", null, null, null, UPDATED, CREATED, UPDATED)
        );
    }

    public static List<AccountFixture> accounts() {
        return List.of(
            new AccountFixture("Active account", "Savings, Active, SGD", ACTIVE_ACCOUNT, ASSIGNED_CLIENT,
                "Savings", "Active", LocalDate.of(2026, 9, 12), new BigDecimal("10.0000"), "SGD", "SG-CBD-01", CREATED),
            new AccountFixture("Pending account", "Savings, Pending, SGD", PENDING_ACCOUNT, ASSIGNED_CLIENT,
                "Savings", "Pending", LocalDate.of(2026, 9, 12), new BigDecimal("0.0000"), "SGD", "SG-CBD-01", CREATED)
        );
    }

    public static List<TransactionFixture> transactions() {
        return List.of(
            new TransactionFixture("Deposit transaction", "DEPOSIT, COMPLETED, SGD", DEPOSIT_TRANSACTION,
                "SEED-BTX-1", ASSIGNED_CLIENT, ACTIVE_ACCOUNT, "DEPOSIT", new BigDecimal("125.5000"), "SGD",
                Instant.parse("2026-10-01T10:00:00Z"), "COMPLETED", Instant.parse("2026-10-01T10:00:00Z"),
                Instant.parse("2026-10-01T10:05:00Z")),
            new TransactionFixture("Withdrawal transaction", "WITHDRAWAL, COMPLETED, SGD", WITHDRAWAL_TRANSACTION,
                "SEED-BTX-2", ASSIGNED_CLIENT, ACTIVE_ACCOUNT, "WITHDRAWAL", new BigDecimal("40.0000"), "SGD",
                Instant.parse("2026-10-01T11:00:00Z"), "COMPLETED", Instant.parse("2026-10-01T11:05:00Z"),
                Instant.parse("2026-10-01T11:05:00Z"))
        );
    }

    private static ClientFixture active(
        String label,
        String detail,
        UUID clientId,
        String firstName,
        String lastName,
        String owningAgentId,
        String email,
        String phone
    ) {
        return new ClientFixture(label, detail, clientId, firstName, lastName, LocalDate.of(1990, 1, 15), "FEMALE",
            email, phone, "10 Marina Boulevard, Tower 2", "Singapore", "Singapore", "Singapore", "018983",
            owningAgentId, "ACTIVE", "APPROVED", owningAgentId, VERIFIED_AT, 0L, null, CREATED, UPDATED);
    }
}
