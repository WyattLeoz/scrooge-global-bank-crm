package com.scrooge.crm.usermanagement.infrastructure.eventbridge;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.infrastructure.config.AuditEventBusProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;

class EventBridgeConfigTest {
    // Register the properties independently, as the application's global scan does,
    // so disabling the adapter cannot conceal an invalid unconditional binding.
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ScannedProperties.class, EventBridgeConfig.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AuditEventBusProperties.class)
    static class ScannedProperties {
    }

    @Test
    void missingOptionalBusSettingsAllowLocalAndTestStartup() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(EventBridgeClient.class);
        });
    }

    @Test
    void configuredBusCreatesTheClientWithoutContactingAws() {
        runner.withPropertyValues("crm.audit-event-bus.name=crm-events",
                "crm.audit-event-bus.region=ap-southeast-1").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(EventBridgeClient.class);
                });
    }

    @Test
    void configuredBusRequiresRegion() {
        runner.withPropertyValues("crm.audit-event-bus.name=crm-events").run(context ->
                assertThat(context.getStartupFailure()).hasRootCauseMessage("crm.audit-event-bus.region must be set"));
    }

    @Test
    void partiallyConfiguredDestinationRequiresBusName() {
        runner.withPropertyValues("crm.audit-event-bus.region=ap-southeast-1").run(context ->
                assertThat(context.getStartupFailure()).hasRootCauseMessage("crm.audit-event-bus.name must be set"));
    }

    @Test
    void explicitlyBlankBusIsRejected() {
        runner.withPropertyValues("crm.audit-event-bus.name=", "crm.audit-event-bus.region=ap-southeast-1")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage("crm.audit-event-bus.name must be set"));
    }
}
