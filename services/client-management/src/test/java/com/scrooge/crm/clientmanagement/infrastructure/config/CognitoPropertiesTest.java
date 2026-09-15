package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CognitoPropertiesTest {

    @Test
    void atLeastOneAllowedClientIsRequired() {
        assertThatIllegalArgumentException().isThrownBy(() -> new CognitoProperties(
            URI.create("https://issuer.example/pool"),
            URI.create("https://issuer.example/pool/.well-known/jwks.json"),
            Set.of(),
            new CognitoProperties.Scopes("clients.read", "clients.write", "internal.access")
        ));
    }

    @Test
    void everyRequiredScopeMustBeConfigured() {
        assertThatIllegalArgumentException().isThrownBy(() -> new CognitoProperties.Scopes(
            "clients.read",
            " ",
            "internal.access"
        ));
    }
}
