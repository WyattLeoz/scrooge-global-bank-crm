package com.scrooge.crm.engagementoutreach.infrastructure.config;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessPort;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort;
import com.scrooge.crm.engagementoutreach.infrastructure.clientmanagement.ClientManagementAccessAdapter;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.DemoAuthorizationAdapter;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.DemoClientAccessAdapter;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.DemoFollowUpSourcesAdapter;
import com.scrooge.crm.engagementoutreach.infrastructure.followup.HttpFollowUpSourcesAdapter;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.DemoModeGuard;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.usermanagement.UserManagementAuthorizationAdapter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the adapters for the configured {@link OutreachMode}. An exhaustive switch rather than
 * Spring profiles or conditions: every mode must name its adapters, and there is no fallback.
 * Integrated mode builds {@link IntegrationClients}, which refuses to start without its settings.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ModeProperties.class, DemoProperties.class, IntegrationProperties.class})
public class AuthorizationAdapterConfig {

    @Bean
    AuthorizationPort authorizationPort(ModeProperties mode, DemoProperties demo,
            ObjectProvider<IntegrationClients> integration) {
        return switch (mode.mode()) {
            case DEMO -> {
                DemoModeGuard.refuseOnAws(System.getenv());
                yield new DemoAuthorizationAdapter(demo.roster());
            }
            case INTEGRATED -> new UserManagementAuthorizationAdapter(integration.getObject());
        };
    }

    @Bean
    FollowUpSourcesPort followUpSourcesPort(ModeProperties mode, ObjectProvider<IntegrationClients> integration) {
        return switch (mode.mode()) {
            case DEMO -> new DemoFollowUpSourcesAdapter();
            case INTEGRATED -> new HttpFollowUpSourcesAdapter(integration.getObject());
        };
    }

    @Bean
    ClientAccessPort clientAccessPort(ModeProperties mode, ObjectProvider<IntegrationClients> integration) {
        return switch (mode.mode()) {
            case DEMO -> DemoClientAccessAdapter.fromSeed();
            case INTEGRATED -> new ClientManagementAccessAdapter(integration.getObject());
        };
    }
}
