package com.scrooge.crm.clientmanagement.infrastructure.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration;
import org.springframework.boot.actuate.endpoint.SecurityContext;
import org.springframework.boot.actuate.endpoint.Show;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.availability.ApplicationAvailabilityAutoConfiguration;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroup;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.AvailabilityProbesAutoConfiguration;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointProperties;
import org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration;
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.health.DataSourceHealthContributorAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class HealthGroupConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(
            ApplicationAvailabilityAutoConfiguration.class,
            EndpointAutoConfiguration.class,
            WebEndpointAutoConfiguration.class,
            HealthContributorRegistryAutoConfiguration.class,
            HealthContributorAutoConfiguration.class,
            DataSourceHealthContributorAutoConfiguration.class,
            HealthEndpointAutoConfiguration.class,
            AvailabilityProbesAutoConfiguration.class
        ))
        .withBean("dataSource", DataSource.class, () -> mock(DataSource.class))
        .withPropertyValues(
            "management.endpoints.web.exposure.include=health,info",
            "management.endpoint.health.probes.enabled=true",
            "management.endpoint.health.group.liveness.include=livenessState",
            "management.endpoint.health.group.readiness.include=readinessState,db",
            "management.endpoint.health.show-details=never"
        );

    @Test
    void healthGroups_distinguishLivenessFromReadiness() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(HealthEndpointProperties.class);
            HealthEndpointProperties properties = context.getBean(HealthEndpointProperties.class);

            assertThat(properties.getShowDetails()).isEqualTo(Show.NEVER);
            assertThat(properties.getGroup()).containsKey("liveness");
            assertThat(properties.getGroup()).containsKey("readiness");

            assertThat(context).hasSingleBean(HealthEndpointGroups.class);
            HealthEndpointGroups groups = context.getBean(HealthEndpointGroups.class);

            HealthEndpointGroup liveness = groups.get("liveness");
            HealthEndpointGroup readiness = groups.get("readiness");

            assertThat(liveness).isNotNull();
            assertThat(readiness).isNotNull();

            // Liveness monitors process health only; excludes database dependency
            assertThat(liveness.isMember("livenessState")).isTrue();
            assertThat(liveness.isMember("db")).isFalse();

            // Readiness monitors service and database dependency
            assertThat(readiness.isMember("readinessState")).isTrue();
            assertThat(readiness.isMember("db")).isTrue();

            // Zero detail leakage: never expose internal database errors or component structures
            assertThat(liveness.showDetails(SecurityContext.NONE)).isFalse();
            assertThat(readiness.showDetails(SecurityContext.NONE)).isFalse();
            assertThat(liveness.showComponents(SecurityContext.NONE)).isFalse();
            assertThat(readiness.showComponents(SecurityContext.NONE)).isFalse();
        });
    }
}
