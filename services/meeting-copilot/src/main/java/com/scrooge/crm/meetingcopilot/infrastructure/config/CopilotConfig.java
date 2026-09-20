package com.scrooge.crm.meetingcopilot.infrastructure.config;

import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Translates {@link CopilotProperties} into the domain's {@link ContextBudget}
 * value and provides the system {@link Clock}, so {@code domain} never
 * imports a config type (ArchUnit-enforced layering).
 */
@Configuration
@EnableConfigurationProperties(CopilotProperties.class)
public class CopilotConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ContextBudget contextBudget(CopilotProperties properties) {
        return new ContextBudget(
                properties.relevanceLookback(), properties.relevanceLookahead(),
                properties.maxItems(), properties.maxCharacters());
    }
}
