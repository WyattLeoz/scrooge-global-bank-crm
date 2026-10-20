package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import java.net.URI;
import java.util.Set;

/** Shared test fixture: a syntactically valid Cognito configuration for the local profile. */
final class Scopes {

    private Scopes() {
    }

    static CognitoProperties cognito() {
        return new CognitoProperties(
            URI.create("https://cognito-idp.ap-southeast-1.amazonaws.com/ap-southeast-1_local"),
            URI.create("https://cognito-idp.ap-southeast-1.amazonaws.com/ap-southeast-1_local/.well-known/jwks.json"),
            Set.of("local-console-frontend"),
            new CognitoProperties.Scopes(
                "client-management/clients.read",
                "client-management/clients.write",
                "client-management/internal.access",
                "accounts.read",
                "accounts.write"
            )
        );
    }
}
