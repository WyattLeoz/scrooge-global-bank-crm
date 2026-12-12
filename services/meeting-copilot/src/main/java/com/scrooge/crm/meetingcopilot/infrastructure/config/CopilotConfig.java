package com.scrooge.crm.meetingcopilot.infrastructure.config;

import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Translates {@link CopilotProperties} into the domain's {@link ContextBudget}
 * value and provides the system {@link Clock}, so {@code domain} never
 * imports a config type (ArchUnit-enforced layering).
 */
@Configuration
@EnableConfigurationProperties({
        CopilotProperties.class, OAuthProperties.class,
        AiProperties.class, CrmProperties.class, TransactionProperties.class})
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

    // Explicit rather than relying on Boot's RestClientAutoConfiguration, which was
    // observed not to register this bean in this application context (Phase 9).
    //
    // The read timeout is sized for a model call (thinking plus a tool round), the slowest thing
    // this module waits on - a default RestClient would wait forever. The CRM clients clone this
    // builder and override it with a short one (see CrmRestClientConfig).
    @Bean
    RestClient.Builder restClientBuilder() {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(90));
        return RestClient.builder().requestFactory(requestFactory);
    }
}
