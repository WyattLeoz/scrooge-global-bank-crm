package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LocalValidationControllerTest {

    private final LegalEntityContext legalEntity = new LegalEntityContext("SG-TEST-ENTITY");
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-13T00:00:00Z"), ZoneOffset.UTC);
    private final LocalValidationController controller = new LocalValidationController(
        new LocalIdentityCatalog(Scopes.cognito()),
        new LocalConsoleProperties(true, "local", "client_management_validation", "SYNTHETIC-DEMO-ONLY"),
        legalEntity,
        new LocalFixtureManifest(legalEntity, clock),
        mock(LocalFixtureSeeder.class),
        mock(LocalDatabaseResetService.class),
        mock(LocalImportService.class),
        new LocalOperationLock()
    );

    @Test
    void capabilitiesAdvertiseTheLegalEntityAndEveryPreset() {
        var capabilities = controller.capabilities();
        assertThat(capabilities.enabled()).isTrue();
        assertThat(capabilities.legalEntityId()).isEqualTo("SG-TEST-ENTITY");
        assertThat(capabilities.database()).isEqualTo("client_management_validation");
        assertThat(capabilities.presets()).extracting(LocalValidationDtos.Preset::id)
            .contains("agent.active-assigned", "internal.machine", "session.expired");
        assertThat(capabilities.presets())
            .allSatisfy(preset -> {
                assertThat(preset.kind()).isIn("human", "internal");
                assertThat(preset.expectation()).isIn("granted", "forbidden", "unauthenticated", "dependency-failure");
            });
    }

    @Test
    void resetSeedAndImportAreAdvertisedAsEnabled() {
        var features = controller.capabilities().features();
        assertThat(features.reset()).isTrue();
        assertThat(features.seed()).isTrue();
        assertThat(features.importRuns()).isTrue();
        assertThat(features.auditSimulation()).isTrue();
    }

    @Test
    void fixtureManifestUsesTheSimulatorIdentifiers() {
        var manifest = controller.fixtures();
        assertThat(manifest.legalEntityId()).isEqualTo("SG-TEST-ENTITY");
        assertThat(manifest.clients()).extracting(LocalValidationDtos.FixtureRecord::id)
            .contains(LocalFixtureManifest.SIMULATOR_CLIENT);
        assertThat(manifest.accounts()).extracting(LocalValidationDtos.FixtureRecord::id)
            .contains(LocalFixtureManifest.SIMULATOR_ACCOUNT);
    }
}
