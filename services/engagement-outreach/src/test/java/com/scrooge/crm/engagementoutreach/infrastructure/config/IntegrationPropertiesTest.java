package com.scrooge.crm.engagementoutreach.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class IntegrationPropertiesTest {
    private static final String USER = "http://user-management.crm.local:8080";
    private static final String CLIENT = "http://client-management.crm.local:8080";
    private static final String CASES = "http://client-request-case-management.crm.local:8080";

    private IntegrationProperties properties(String user, String client, String token, List<String> origins) {
        return properties(user, client, token, origins, null);
    }

    private IntegrationProperties properties(String user, String client, String token, List<String> origins, String cases) {
        return new IntegrationProperties(user, client, token, "test-client", "test-only-secret", "sg", "test-key",
                Base64.getEncoder().encodeToString(new byte[32]), "user-management/authorization.check",
                "user-management/audit-events.write", "client-management/internal.access", origins, cases);
    }

    @Test void theCaseServiceIsOptionalAndPrivateHttpToItNeedsItsOwnOrigin() {
        String token = "https://issuer.example/oauth2/token";
        assertThatCode(() -> properties(USER, CLIENT, token, List.of(USER, CLIENT), "").requireComplete())
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> properties(USER, CLIENT, token, List.of(USER, CLIENT), CASES).requireComplete())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("case-management-base-url");
        assertThatCode(() -> properties(USER, CLIENT, token, List.of(USER, CLIENT, CASES), CASES).requireComplete())
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> properties(USER, CLIENT, token, List.of(USER, CLIENT, "http://cases.crm.local:8080"),
                "http://cases.crm.local:8080").requireComplete()).isInstanceOf(IllegalStateException.class);
    }

    @Test void privateHttpRequiresExplicitExactOrigins() {
        assertThatThrownBy(() -> properties(USER, CLIENT, "https://issuer.example/oauth2/token", List.of()).requireComplete())
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> properties(USER, CLIENT, "https://issuer.example/oauth2/token", List.of(USER, CLIENT)).requireComplete())
                .doesNotThrowAnyException();
        for (String invalid : List.of(USER + "/extra", USER + "?query=1", USER + "#fragment",
                "http://user-management.crm.local:8081", "http://user-management.crm.local.evil:8080",
                "http://evil@user-management.crm.local:8080")) {
            assertThatThrownBy(() -> properties(invalid, CLIENT, "https://issuer.example/oauth2/token", List.of(USER, CLIENT)).requireComplete())
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void privateExceptionNeverAppliesToTokenEndpointOrArbitraryHosts() {
        assertThatThrownBy(() -> properties(USER, CLIENT, USER, List.of(USER, CLIENT)).requireComplete())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> properties("http://other.internal", CLIENT, "https://issuer.example/token",
                List.of("http://other.internal", CLIENT)).requireComplete()).isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> properties("https://user.example", "https://client.example", "https://issuer.example/token", List.of()).requireComplete())
                .doesNotThrowAnyException();
    }

    @Test void deploymentAllowlistBindsWithoutChangingLocalDefaults() {
        var source = new MapConfigurationPropertySource(java.util.Map.of(
                "crm.outreach.integration.allowed-private-http-origins", USER + "," + CLIENT));
        var bound = new Binder(source).bind("crm.outreach.integration", Bindable.of(IntegrationProperties.class)).get();
        org.assertj.core.api.Assertions.assertThat(bound.allowedPrivateHttpOrigins()).containsExactly(USER, CLIENT);
    }
}
