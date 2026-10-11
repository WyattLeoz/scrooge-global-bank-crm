package com.scrooge.crm.meetingcopilot.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

/**
 * The defaults the service ships with, read from the real {@code src/main/resources/application.yml} (the test
 * classpath has its own file, which would hide them) and bound through an empty environment so a developer's own
 * {@code CRM_COPILOT_*} variables cannot change the answer.
 */
class CopilotPropertiesDefaultsTest {

    @Test
    void theShippedWindowLooksNinetyDaysBackAndTwoWeeksAheadSoNextWeeksMeetingIsFound() throws IOException {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addLast(
                new YamlPropertySourceLoader().load("main", new FileSystemResource("src/main/resources/application.yml")).get(0));

        CopilotProperties bound = Binder.get(environment).bind("crm.copilot", CopilotProperties.class).get();

        assertThat(bound.relevanceLookback()).isEqualTo(Duration.ofDays(90));
        // Was 2 days, which left a meeting the following Monday outside the window whenever prep was opened on the Saturday.
        assertThat(bound.relevanceLookahead()).isEqualTo(Duration.ofDays(14));
    }
}
