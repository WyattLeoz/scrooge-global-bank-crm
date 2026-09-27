package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class UserManagementPropertiesTest {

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
        assertThatIllegalArgumentException()
            .isThrownBy(() -> properties("https://user-management.example.internal", Duration.ofMillis(251)));
        assertThatIllegalArgumentException()
            .isThrownBy(() -> properties("https://user-management.example.internal", Duration.ZERO));
    }

    private UserManagementProperties properties(String baseUrl, Duration timeout) {
        return new UserManagementProperties(URI.create(baseUrl), timeout, "SG-TEST-ENTITY");
    }
}
