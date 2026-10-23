package com.scrooge.crm.engagementoutreach.support;

import com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties;
import java.util.Base64;

/** Integration settings that point every dependency at a {@link StubServer}. */
public final class IntegrationFixtures {

    /** A fixed test-only AES-256 key. */
    public static final String AUDIT_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    private IntegrationFixtures() {
    }

    public static IntegrationProperties propertiesFor(StubServer stub) {
        return new IntegrationProperties(stub.baseUrl(), stub.baseUrl(), stub.baseUrl() + StubServer.TOKEN_PATH,
                "outreach-machine-test", "test-secret", "sg", "test-key-1", AUDIT_KEY,
                "user-management/authorization.check", "user-management/audit-events.write",
                "client-management/internal.access");
    }
}
