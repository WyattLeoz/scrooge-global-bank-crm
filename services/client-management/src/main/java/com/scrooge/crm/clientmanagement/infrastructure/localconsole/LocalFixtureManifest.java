package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.FixtureManifest;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.FixtureRecord;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Reports the server-owned fixture set to the Validation Workspace. The identifiers come from
 * {@link LocalFixtures}, the same source the seeder inserts, so they cannot drift. Seeding and reset
 * are only enabled when the backend advertises them in the capability response.
 */
@Component
public class LocalFixtureManifest {

    static final String SIMULATOR_CLIENT = LocalFixtures.ASSIGNED_CLIENT.toString();
    static final String SIMULATOR_ACCOUNT = LocalFixtures.ACTIVE_ACCOUNT.toString();

    private final LegalEntityContext legalEntity;
    private final Clock clock;

    public LocalFixtureManifest(LegalEntityContext legalEntity, Clock clock) {
        this.legalEntity = legalEntity;
        this.clock = clock;
    }

    public FixtureManifest manifest() {
        return new FixtureManifest(
            Instant.now(clock).toString(),
            legalEntity.id(),
            LocalFixtures.clients(legalEntity.id()).stream()
                .map(fixture -> new FixtureRecord(fixture.label(), fixture.clientId().toString(), fixture.detail()))
                .toList(),
            LocalFixtures.accounts().stream()
                .map(fixture -> new FixtureRecord(fixture.label(), fixture.accountId().toString(), fixture.detail()))
                .toList(),
            LocalFixtures.transactions().stream()
                .map(fixture -> new FixtureRecord(fixture.label(), fixture.transactionId().toString(), fixture.detail()))
                .toList(),
            List.of(
                "Seed identifiers match the bank files in services/client-management/demo/transaction-scenarios/ "
                    + "(client " + SIMULATOR_CLIENT + ", account " + SIMULATOR_ACCOUNT + ").",
                "Seeded transactions use source system " + LocalFixtures.SEED_SOURCE_SYSTEM
                    + " so they do not collide with the simulator's import idempotency key."
            )
        );
    }
}
