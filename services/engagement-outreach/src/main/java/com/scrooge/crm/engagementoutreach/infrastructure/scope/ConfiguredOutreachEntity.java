package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ModeProperties;
import org.springframework.stereotype.Component;

/** The configured legal entity: {@code crm.outreach.integration.legal-entity-id}, or {@code sg} in demo mode. */
@Component
public class ConfiguredOutreachEntity implements OutreachEntity {

    /** The demo seed's legal entity. */
    public static final String DEMO_ENTITY = "sg";

    private final String entity;

    public ConfiguredOutreachEntity(ModeProperties mode, IntegrationProperties integration) {
        this.entity = switch (mode.mode()) {
            case DEMO -> DEMO_ENTITY;
            case INTEGRATED -> integration.requireComplete().legalEntityId();
        };
    }

    @Override
    public String entity() {
        return entity;
    }
}
