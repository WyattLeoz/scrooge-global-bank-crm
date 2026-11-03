package com.scrooge.crm.engagementoutreach.support;

import com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties;
import java.time.Duration;
import java.util.Base64;
import java.util.function.Predicate;
import org.springframework.test.context.DynamicPropertyRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Integration settings that point every dependency at a {@link StubServer}. */
public final class IntegrationFixtures {

    /** A fixed test-only AES-256 key. */
    public static final String AUDIT_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    public static final String CHECKS = "/internal/v1/authorization-checks";
    public static final String DECISIONS = "/internal/v1/client-access-decisions";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private IntegrationFixtures() {
    }

    public static IntegrationProperties propertiesFor(StubServer stub) {
        return new IntegrationProperties(stub.baseUrl(), stub.baseUrl(), stub.baseUrl() + StubServer.TOKEN_PATH,
                "outreach-machine-test", "test-secret", "sg", "test-key-1", AUDIT_KEY,
                "user-management/authorization.check", "user-management/audit-events.write",
                "client-management/internal.access", java.util.List.of(), stub.baseUrl());
    }

    /** Integrated mode with every dependency at the stub. */
    public static void register(DynamicPropertyRegistry registry, StubServer stub) {
        var settings = propertiesFor(stub);
        registry.add("crm.outreach.integration.user-management-base-url", settings::userManagementBaseUrl);
        registry.add("crm.outreach.integration.client-management-base-url", settings::clientManagementBaseUrl);
        registry.add("crm.outreach.integration.case-management-base-url", settings::caseManagementBaseUrl);
        registry.add("crm.outreach.integration.token-uri", settings::tokenUri);
        registry.add("crm.outreach.integration.client-id", settings::clientId);
        registry.add("crm.outreach.integration.client-secret", settings::clientSecret);
        registry.add("crm.outreach.integration.legal-entity-id", settings::legalEntityId);
        registry.add("crm.outreach.integration.audit-key-id", settings::auditKeyId);
        registry.add("crm.outreach.integration.audit-key", settings::auditKey);
    }

    /** User Management grants every caller the AGENT role. */
    public static void grantsAgents(StubServer stub) {
        stub.respond(CHECKS, request -> {
            String subject = JSON.readTree(request).path("subject").asString();
            return new StubServer.Response(200, """
                    {"granted":true,"userId":"%s","role":"AGENT","accountStatus":"ACTIVE","denialReason":null,
                     "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(subject), Duration.ZERO);
        });
    }

    /** Client Management answers every access decision, echoing what was asked, allowed when {@code allowed} holds. */
    public static void decides(StubServer stub, Predicate<JsonNode> allowed) {
        stub.respond(DECISIONS, request -> {
            JsonNode asked = JSON.readTree(request);
            return new StubServer.Response(200, """
                    {"allowed":%s,"clientId":"%s","legalEntityId":"%s","action":"%s","reason":%s,
                     "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(allowed.test(asked),
                    asked.path("clientId").asString(), asked.path("legalEntityId").asString(),
                    asked.path("action").asString(), allowed.test(asked) ? "null" : "\"CLIENT_UNAVAILABLE\""),
                    Duration.ZERO);
        });
    }

    public static void allowsEverything(StubServer stub) {
        decides(stub, asked -> true);
    }
}
