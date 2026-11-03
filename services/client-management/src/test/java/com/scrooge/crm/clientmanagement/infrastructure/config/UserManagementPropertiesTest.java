package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class UserManagementPropertiesTest {

    @Test
    void privateHttpRequiresAnExactExplicitAllowance() {
        URI allowed = URI.create("http://user-management.crm.local:8080");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> properties(allowed.toString(), Duration.ofMillis(250)));
        assertThatCode(() -> new UserManagementProperties(allowed, Duration.ofMillis(250), "SG", allowed))
            .doesNotThrowAnyException();
        for (String url : new String[] {
            "http://other.crm.local:8080", "http://user-management.crm.local:8081",
            "http://user-management.crm.local:8080/api", "http://user-management.crm.local:8080?x=1",
            "http://user-management.crm.local:8080#fragment", "http://user@user-management.crm.local:8080"
        }) {
            assertThatIllegalArgumentException()
                .isThrownBy(() -> new UserManagementProperties(URI.create(url), Duration.ofMillis(250), "SG", allowed));
        }
    }

    @Test
    void explicitAllowanceCannotBypassUrlStructureChecks() {
        for (String url : new String[] {
            "http://user-management.crm.local:8080/api", "http://user-management.crm.local:8080?x=1",
            "http://user-management.crm.local:8080#fragment", "http://user@user-management.crm.local:8080"
        }) {
            URI invalid = URI.create(url);
            assertThatIllegalArgumentException()
                .isThrownBy(() -> new UserManagementProperties(invalid, Duration.ofMillis(250), "SG", invalid));
        }
    }

    @Test
    void httpsAndLoopbackBaseUrlsAreAccepted() {
        assertThatCode(() -> properties("https://user-management.example.internal", Duration.ofMillis(250)))
            .doesNotThrowAnyException();
        assertThatCode(() -> properties("http://127.0.0.1:8081", Duration.ofMillis(100)))
            .doesNotThrowAnyException();
    }

    @Test
    void remotePlainHttpAndBaseUrlPathsAreRejected() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> properties("http://user-management.example.internal", Duration.ofMillis(250)));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> properties("https://user-management.example.internal/api", Duration.ofMillis(250)));
    }

    @Test
    void timeoutCannotExceedContractMaximum() {
        assertThatCode(() -> properties("https://user-management.example.internal", Duration.ofSeconds(2)))
            .doesNotThrowAnyException();
        assertThatIllegalArgumentException()
            .isThrownBy(() -> properties("https://user-management.example.internal", Duration.ofMillis(5001)));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> properties("https://user-management.example.internal", Duration.ZERO));
    }

    private UserManagementProperties properties(String baseUrl, Duration timeout) {
        return new UserManagementProperties(URI.create(baseUrl), timeout, "SG-TEST-ENTITY", null);
    }
}
