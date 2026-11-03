package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalFixtures.AccountFixture;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalFixtures.ClientFixture;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalFixtures.TransactionFixture;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.SeedResponse;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seeds the deterministic local fixture set. Rows are inserted with {@code ON CONFLICT DO NOTHING}
 * so repeated seeding is idempotent and never fails on an already-seeded database. The seeder writes
 * directly (fixture code), which is the narrow exception the plan allows for states that ordinary
 * use cases cannot reach; ordinary reads/lists continue to run through the real service.
 */
@Service
@Profile("local-console")
public class LocalFixtureSeeder {

    static final String SCHEMA = "client_management";

    private final JdbcTemplate jdbc;
    private final LocalDatabaseGuard guard;
    private final LocalFixtureManifest manifest;
    private final LegalEntityContext legalEntity;
    private final Clock clock;
    private final AssignmentGuardPort assignmentGuards;

    public LocalFixtureSeeder(
        JdbcTemplate jdbc,
        LocalDatabaseGuard guard,
        LocalFixtureManifest manifest,
        LegalEntityContext legalEntity,
        Clock clock,
        AssignmentGuardPort assignmentGuards
    ) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.manifest = manifest;
        this.legalEntity = legalEntity;
        this.clock = clock;
        this.assignmentGuards = assignmentGuards;
    }

    @Transactional
    public SeedResponse seed() {
        guard.requireDedicatedValidationDatabase();
        String entity = legalEntity.id();
        // Lock all owners in a consistent order before inserting any fixture rows.
        LocalFixtures.clients(entity).stream().map(ClientFixture::owningAgentId).distinct().sorted()
            .forEach(agent -> assignmentGuards.assertCanAssign(entity, agent));
        Map<String, Long> created = new LinkedHashMap<>();
        created.put("client", (long) insertClients(entity));
        created.put("bank_account", (long) insertAccounts(entity));
        created.put("bank_transaction", (long) insertTransactions(entity));
        return new SeedResponse(manifest.manifest(), created, clock.instant().toString());
    }

    private int insertClients(String entity) {
        String sql = """
            INSERT INTO client_management.client (
                record_id, client_id, legal_entity_id, owning_agent_id, first_name, last_name, date_of_birth,
                gender, email_normalized, phone_canonical, address, city, state, country, postal_code,
                lifecycle, verification_status, verified_by, verified_at, verified_profile_version,
                created_at, updated_at, deleted_at, record_version,
                nric_ciphertext, nric_key_id, nric_hmac, nric_last4)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,
                '\\x00'::bytea, 'local-fixture', encode(sha256(convert_to(?, 'UTF8')), 'hex'), '000F')
            ON CONFLICT (record_id) DO NOTHING
            """;
        int total = 0;
        for (ClientFixture fixture : LocalFixtures.clients(entity)) {
            total += jdbc.update(sql, new PreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps) throws SQLException {
                    ps.setObject(1, recordId("client", fixture.clientId()));
                    ps.setObject(2, fixture.clientId());
                    ps.setString(3, entity);
                    ps.setString(4, fixture.owningAgentId());
                    ps.setString(5, fixture.firstName());
                    ps.setString(6, fixture.lastName());
                    ps.setObject(7, fixture.dateOfBirth());
                    ps.setString(8, fixture.gender());
                    ps.setString(9, fixture.email().toLowerCase(java.util.Locale.ROOT));
                    ps.setString(10, fixture.phone());
                    ps.setString(11, fixture.address());
                    ps.setString(12, fixture.city());
                    ps.setString(13, fixture.state());
                    ps.setString(14, fixture.country());
                    ps.setString(15, fixture.postalCode());
                    ps.setString(16, fixture.lifecycle());
                    ps.setString(17, fixture.verificationStatus());
                    setNullableString(ps, 18, fixture.verifiedBy());
                    setNullableInstant(ps, 19, fixture.verifiedAt());
                    setNullableLong(ps, 20, fixture.verifiedProfileVersion());
                    ps.setObject(21, timestamp(fixture.createdAt()));
                    ps.setObject(22, timestamp(fixture.updatedAt()));
                    setNullableInstant(ps, 23, fixture.deletedAt());
                    // V39 needs an NRIC/FIN on every live client: a placeholder, unique per fixture, not a real number.
                    ps.setString(24, entity + ":" + fixture.clientId());
                }
            });
        }
        return total;
    }

    private int insertAccounts(String entity) {
        String sql = """
            INSERT INTO client_management.bank_account (
                account_id, client_id, legal_entity_id, account_type, account_status, opening_date,
                initial_deposit, currency, branch_id, created_at, record_version)
            VALUES (?,?,?,?,?,?,?,?,?,?,0)
            ON CONFLICT (account_id) DO NOTHING
            """;
        int total = 0;
        for (AccountFixture fixture : LocalFixtures.accounts()) {
            total += jdbc.update(sql, new PreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps) throws SQLException {
                    ps.setObject(1, fixture.accountId());
                    ps.setObject(2, fixture.clientId());
                    ps.setString(3, entity);
                    ps.setString(4, fixture.accountType());
                    ps.setString(5, fixture.accountStatus());
                    ps.setObject(6, fixture.openingDate());
                    ps.setBigDecimal(7, fixture.initialDeposit());
                    ps.setString(8, fixture.currency());
                    ps.setString(9, fixture.branchId());
                    ps.setObject(10, timestamp(fixture.createdAt()));
                }
            });
        }
        return total;
    }

    private int insertTransactions(String entity) {
        String sql = """
            INSERT INTO client_management.bank_transaction (
                transaction_id, source_system, bank_transaction_id, client_id, account_id, legal_entity_id,
                type, amount, currency, occurred_at, status, source_updated_at, imported_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT (transaction_id) DO NOTHING
            """;
        int total = 0;
        for (TransactionFixture fixture : LocalFixtures.transactions()) {
            total += jdbc.update(sql, new PreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps) throws SQLException {
                    ps.setObject(1, fixture.transactionId());
                    ps.setString(2, LocalFixtures.SEED_SOURCE_SYSTEM);
                    ps.setString(3, fixture.bankTransactionId());
                    ps.setObject(4, fixture.clientId());
                    ps.setObject(5, fixture.accountId());
                    ps.setString(6, entity);
                    ps.setString(7, fixture.type());
                    ps.setBigDecimal(8, fixture.amount());
                    ps.setString(9, fixture.currency());
                    ps.setObject(10, timestamp(fixture.occurredAt()));
                    ps.setString(11, fixture.status());
                    ps.setObject(12, timestamp(fixture.sourceUpdatedAt()));
                    ps.setObject(13, timestamp(fixture.importedAt()));
                }
            });
        }
        return total;
    }

    private static UUID recordId(String scope, UUID identifier) {
        return UUID.nameUUIDFromBytes((scope + ":" + identifier).getBytes(StandardCharsets.UTF_8));
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value);
        }
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static void setNullableInstant(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setObject(index, timestamp(value));
        }
    }
}
