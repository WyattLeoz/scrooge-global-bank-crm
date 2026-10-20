package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.Capabilities;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.Features;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.FixtureManifest;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.ImportRunEvidence;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.Preset;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.ResetRequest;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.ResetResponse;
import com.scrooge.crm.clientmanagement.infrastructure.localconsole.LocalValidationDtos.SeedResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Local-only capability discovery, fixture, reset and bounded-import endpoints. These routes exist
 * only under the {@code local-console} profile; a normal profile denies them. Capability discovery is
 * anonymous bootstrap; every other route requires a valid local identity and targets only the
 * dedicated validation database.
 */
@RestController
@Profile("local-console")
@RequestMapping("/local-validation/v1")
public class LocalValidationController {

    private final LocalIdentityCatalog catalog;
    private final LocalConsoleProperties properties;
    private final LegalEntityContext legalEntity;
    private final LocalFixtureManifest fixtureManifest;
    private final LocalFixtureSeeder seeder;
    private final LocalDatabaseResetService resetService;
    private final LocalImportService importService;
    private final LocalOperationLock lock;

    public LocalValidationController(
        LocalIdentityCatalog catalog,
        LocalConsoleProperties properties,
        LegalEntityContext legalEntity,
        LocalFixtureManifest fixtureManifest,
        LocalFixtureSeeder seeder,
        LocalDatabaseResetService resetService,
        LocalImportService importService,
        LocalOperationLock lock
    ) {
        this.catalog = catalog;
        this.properties = properties;
        this.legalEntity = legalEntity;
        this.fixtureManifest = fixtureManifest;
        this.seeder = seeder;
        this.resetService = resetService;
        this.importService = importService;
        this.lock = lock;
    }

    @GetMapping("/capabilities")
    public Capabilities capabilities() {
        return new Capabilities(
            properties.active(),
            properties.environment(),
            legalEntity.id(),
            properties.database(),
            catalog.list().stream().map(Preset::from).toList(),
            new Features(true, true, true, true)
        );
    }

    @GetMapping("/fixtures")
    public FixtureManifest fixtures() {
        return fixtureManifest.manifest();
    }

    @PostMapping("/seed")
    public SeedResponse seed() {
        return lock.exclusive(seeder::seed);
    }

    @PostMapping("/reset")
    public ResetResponse reset(@RequestBody ResetRequest request) {
        if (!request.confirm()) {
            throw new LocalDatabaseOperationRefusedException("Reset requires explicit confirmation");
        }
        if (request.reason() == null || request.reason().isBlank()) {
            throw new LocalDatabaseOperationRefusedException("Reset requires a reason");
        }
        return lock.exclusive(() -> resetService.reset(request.reason()));
    }

    @PostMapping("/import-runs")
    public ImportRunEvidence importRuns() {
        return lock.exclusive(importService::runImport);
    }
}
