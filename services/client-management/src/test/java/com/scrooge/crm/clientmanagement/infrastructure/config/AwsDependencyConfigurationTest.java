package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

class AwsDependencyConfigurationTest {

    @Test
    void awsDependencyPropertiesBindWithThePrivateEndpointAndUnavailableAccountService() throws IOException {
        var awsProperties = new YamlPropertySourceLoader()
            .load("aws", new ClassPathResource("application-aws.yml")).getFirst();
        new ApplicationContextRunner()
            .withUserConfiguration(DependencyConfiguration.class)
            .withInitializer(context -> context.getEnvironment().getPropertySources().addLast(awsProperties))
            .withPropertyValues(
                "crm.user-management.base-url=http://user-management.crm.local:8080",
                "crm.user-management.timeout=250ms",
                "crm.user-management.legal-entity-id=sg",
                "crm.account-management.timeout=250ms"
            )
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(UserManagementProperties.class).baseUrl())
                    .isEqualTo(URI.create("http://user-management.crm.local:8080"));
                // Consolidation removed the standalone Account Management client and its properties bean.
                assertThat(context.getEnvironment().getProperty("crm.account-management.base-url"))
                    .isEqualTo("http://127.0.0.1:8082");
            });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(UserManagementProperties.class)
    static class DependencyConfiguration {
    }
}
