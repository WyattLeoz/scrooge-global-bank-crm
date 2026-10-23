package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.infrastructure.config.*;
import com.scrooge.crm.engagementoutreach.infrastructure.snapshot.SnapshotCheckpoints;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

@Component("outreachEntity")
public class ConfiguredOutreachEntity implements OutreachEntity, SmartInitializingSingleton {
    private final ModeProperties mode;
    private final IntegrationProperties integration;
    private final SnapshotCheckpoints checkpoints;
    public ConfiguredOutreachEntity(ModeProperties mode, IntegrationProperties integration, SnapshotCheckpoints checkpoints) {
        this.mode = mode; this.integration = integration; this.checkpoints = checkpoints;
        if (integrated()) integration.requireComplete();
    }
    public boolean integrated() { return mode.mode() == OutreachMode.INTEGRATED; }
    public String entity() { return integrated() ? integration.legalEntityId() : "sg"; }
    public void afterSingletonsInstantiated() {
        if (integrated()) {
            try { checkpoints.requireLocal(entity(), integration.clientId()); }
            catch (RuntimeException failure) { throw new IllegalStateException("Outreach database entity/source configuration is inconsistent; owner reconciliation required"); }
        }
    }
}
