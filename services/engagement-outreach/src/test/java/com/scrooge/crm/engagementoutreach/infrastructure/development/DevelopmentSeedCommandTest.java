package com.scrooge.crm.engagementoutreach.infrastructure.development;

import static org.assertj.core.api.Assertions.*;

import com.scrooge.crm.engagementoutreach.domain.client.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ScheduledWorkersConfig;

class DevelopmentSeedCommandTest {
    static final String OWNER = "a1111111-1111-4111-8111-111111111111";

    static Map<String, String> enabled() {
        return new HashMap<>(Map.of("CRM_OUTREACH_DEVELOPMENT_SEED_ENABLED", "true",
                "CRM_DEPLOYMENT_ENVIRONMENT", "dev", "CRM_OUTREACH_MODE", "integrated"));
    }

    @Test void matchesSharedPythonUuid5ClientIdentifiers() {
        assertThat(DevelopmentSeedIds.client(OWNER, 0)).hasToString("721af59b-704c-57e9-8af7-0bb1e35ebb63");
        assertThat(DevelopmentSeedIds.client(OWNER.toUpperCase(), 1)).hasToString("b14cc8f4-73bb-5073-a3a7-868afb887a2b");
        assertThat(DevelopmentSeedIds.client(OWNER, 2)).hasToString("7f7edf0e-184d-5d66-bde7-9f037bc622fa");
    }

    @Test void requiresExplicitDevelopmentEnablementAndIntegratedMode() {
        assertThat(DevelopmentSeedCommand.Settings.from(enabled()).waitTime()).hasSeconds(1200);
        for (String key : enabled().keySet()) {
            var settings = enabled(); settings.remove(key);
            assertThatThrownBy(() -> DevelopmentSeedCommand.Settings.from(settings)).isInstanceOf(IllegalStateException.class);
        }
        for (String environment : List.of("prod", "production", "")) {
            var settings = enabled(); settings.put("CRM_DEPLOYMENT_ENVIRONMENT", environment);
            assertThatThrownBy(() -> DevelopmentSeedCommand.Settings.from(settings)).isInstanceOf(IllegalStateException.class);
        }
        var demo = enabled(); demo.put("CRM_OUTREACH_MODE", "demo");
        assertThatThrownBy(() -> DevelopmentSeedCommand.Settings.from(demo)).isInstanceOf(IllegalStateException.class);
    }

    @Test void boundsWaitingAndAllowsLocalImmediateRun() {
        var settings = enabled(); settings.put("CRM_DEPLOYMENT_ENVIRONMENT", "local");
        settings.put("CRM_OUTREACH_DEVELOPMENT_SEED_WAIT_SECONDS", "0");
        assertThat(DevelopmentSeedCommand.Settings.from(settings).waitTime()).isZero();
        for (String invalid : List.of("-1", "1201", "invalid")) {
            settings.put("CRM_OUTREACH_DEVELOPMENT_SEED_WAIT_SECONDS", invalid);
            assertThatThrownBy(() -> DevelopmentSeedCommand.Settings.from(settings)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void maintenanceCanDisableTheSchedulingInfrastructure() {
        var context = new ApplicationContextRunner().withUserConfiguration(ScheduledWorkersConfig.class);
        context.run(c -> assertThat(c).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
        context.withPropertyValues("crm.outreach.scheduling.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test void onlyRecognizesSynchronizedClientsWhoseCurrentOwnerMatchesTheSharedSeed() {
        var id = DevelopmentSeedIds.client(OWNER, 0);
        assertThat(IntegratedDevelopmentSeeder.slot(client(id, OWNER, SnapshotSource.SYNC, ClientLifecycle.ACTIVE))).isZero();
        assertThat(IntegratedDevelopmentSeeder.slot(client(UUID.randomUUID(), OWNER, SnapshotSource.SYNC, ClientLifecycle.ACTIVE))).isNegative();
        assertThat(IntegratedDevelopmentSeeder.slot(client(id, "different-owner", SnapshotSource.SYNC, ClientLifecycle.ACTIVE))).isNegative();
        assertThat(IntegratedDevelopmentSeeder.slot(client(id, OWNER, SnapshotSource.DEMO_SEED, ClientLifecycle.ACTIVE))).isNegative();
        assertThat(IntegratedDevelopmentSeeder.slot(client(id, OWNER, SnapshotSource.SYNC, ClientLifecycle.DELETED))).isNegative();
    }

    static ClientProfileSnapshot client(UUID id, String owner, SnapshotSource source, ClientLifecycle lifecycle) {
        return new ClientProfileSnapshot(id, "test-entity", owner, "Synthetic client", LocalDate.of(1980, 1, 1),
                LocalDate.of(2020, 1, 1), lifecycle, VerificationStatus.APPROVED, List.of("Savings"), 1,
                BigDecimal.ZERO, source, Instant.parse("2026-10-27T02:00:00Z"));
    }
}
