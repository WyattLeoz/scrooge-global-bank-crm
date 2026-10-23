package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CognitoPropertiesTest {

    private static final URI ISSUER = URI.create(
        "https://cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE"
    );
    private static final URI JWK_SET = URI.create(
        "https://cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE/.well-known/jwks.json"
    );

    @Test
    void outreachIsAbsentByDefaultAndCannotReuseAnExistingCallerId() {
        var existing = properties(ISSUER, JWK_SET);
        assertThat(existing.isOutreachClient("test-outreach")).isFalse();
        assertThat(new CognitoProperties(ISSUER, JWK_SET, existing.allowedClientIds(), scopes(), " ")
                .isOutreachClient(" ")).isFalse();
        assertThatIllegalArgumentException().isThrownBy(() -> new CognitoProperties(ISSUER, JWK_SET,
                existing.allowedClientIds(), scopes(), existing.allowedClientIds().iterator().next()));
    }

    @Test
    void atLeastOneAllowedClientIsRequired() {
        assertThatIllegalArgumentException().isThrownBy(() -> new CognitoProperties(
            ISSUER,
            JWK_SET,
            Set.of(),
            scopes()
        ));
    }

    @Test
    void everyRequiredScopeMustBeConfigured() {
        assertThatIllegalArgumentException().isThrownBy(() -> new CognitoProperties.Scopes(
            "clients.read",
            " ",
            "internal.access",
            "accounts.read",
            "accounts.write"
        ));
    }

    @Test
    void accountResourceServerScopesAreCarriedVerbatim() {
        CognitoProperties properties = properties(ISSUER, JWK_SET);

        assertThat(properties.scopes().accountsRead()).isEqualTo("accounts.read");
        assertThat(properties.scopes().accountsWrite()).isEqualTo("accounts.write");
    }

    @Test
    void blankAccountScopeIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new CognitoProperties.Scopes(
            "clients.read",
            "clients.write",
            "internal.access",
            " ",
            "accounts.write"
        ));
    }

    @Test
    void insecureOrNonCognitoIssuerIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> properties(
            URI.create("http://cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE"),
            URI.create("http://cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE/.well-known/jwks.json")
        ));
        assertThatIllegalArgumentException().isThrownBy(() -> properties(
            URI.create("https://metadata.example/us-east-1_EXAMPLE"),
            URI.create("https://metadata.example/us-east-1_EXAMPLE/.well-known/jwks.json")
        ));
    }

    @Test
    void issuerWithUnexpectedUrlComponentsIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> properties(
            URI.create("https://user@cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE"),
            JWK_SET
        ));
        assertThatIllegalArgumentException().isThrownBy(() -> properties(
            URI.create("https://cognito-idp.us-east-1.amazonaws.com:8443/us-east-1_EXAMPLE"),
            JWK_SET
        ));
        assertThatIllegalArgumentException().isThrownBy(() -> properties(
            URI.create("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE?source=test"),
            JWK_SET
        ));
    }

    @Test
    void jwkSetMustBelongToTheConfiguredIssuer() {
        assertThatIllegalArgumentException().isThrownBy(() -> properties(
            ISSUER,
            URI.create("https://cognito-idp.us-west-2.amazonaws.com/us-west-2_OTHER/.well-known/jwks.json")
        ));
        assertThatIllegalArgumentException().isThrownBy(() -> properties(
            ISSUER,
            URI.create("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE/keys.json")
        ));
    }

    @Test
    void originalAndUpdatedCognitoIssuersAreAccepted() {
        properties(ISSUER, JWK_SET);
        properties(
            URI.create("https://issuer-cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE"),
            URI.create("https://issuer-cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE/.well-known/jwks.json")
        );
    }

    private CognitoProperties properties(URI issuer, URI jwkSet) {
        return new CognitoProperties(issuer, jwkSet, Set.of("frontend-client"), scopes());
    }

    private CognitoProperties.Scopes scopes() {
        return new CognitoProperties.Scopes("clients.read", "clients.write", "internal.access", "accounts.read", "accounts.write");
    }
}
