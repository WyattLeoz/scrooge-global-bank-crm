package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class LocalConsoleProfileGuardTest {

    @Test
    void rejectsIncompatibleProfileCombinations() {
        for (String incompatible : new String[] { "prod", "importer", "account-migration" }) {
            var environment = new MockEnvironment();
            environment.setActiveProfiles("local-console", incompatible);
            assertThatThrownBy(() -> new LocalConsoleProfileGuard(environment).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(incompatible);
        }
    }

    @Test
    void acceptsTheLocalProfileOnItsOwn() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("local-console");
        assertThatCode(() -> new LocalConsoleProfileGuard(environment).afterPropertiesSet()).doesNotThrowAnyException();
    }
}
