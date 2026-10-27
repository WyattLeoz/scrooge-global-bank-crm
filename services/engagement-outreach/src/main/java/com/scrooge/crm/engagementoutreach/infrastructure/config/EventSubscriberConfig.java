package com.scrooge.crm.engagementoutreach.infrastructure.config;

import com.scrooge.crm.engagementoutreach.domain.event.EventSubscriberPort;
import com.scrooge.crm.engagementoutreach.infrastructure.demo.LoggingAuditSubscriber;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.usermanagement.SharedAuditSubscriber;
import com.scrooge.crm.engagementoutreach.infrastructure.usermanagement.AuditEnvelopeStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import com.scrooge.crm.engagementoutreach.infrastructure.eventbridge.AuditEventBridgeConfig.AuditSubscriberFactory;

/**
 * The event subscribers for the configured {@link OutreachMode}. Same exhaustive switch as the
 * authorization adapter: every mode names its subscribers.
 */
@Configuration(proxyBeanMethods = false)
public class EventSubscriberConfig {

    /** The shared audit trail (spec §12): logged locally in demo mode, User Management's audit store when integrated. */
    @Bean
    EventSubscriberPort sharedAuditSubscriber(ModeProperties mode, ObjectProvider<IntegrationClients> integration,
            ObjectProvider<AuditEnvelopeStore> envelopes,
            ObjectProvider<AuditSubscriberFactory> eventBridge) {
        return switch (mode.mode()) {
            case DEMO -> new LoggingAuditSubscriber();
            case INTEGRATED -> eventBridge.getIfAvailable() != null ? eventBridge.getObject().create()
                    : new SharedAuditSubscriber(integration.getObject(), envelopes.getObject());
        };
    }
}
