package com.scrooge.crm.usermanagement.infrastructure.security;

import java.io.Serial;
import java.util.Collection;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * An authenticated caller whose principal is a domain type rather than the raw token.
 *
 * <p>The principal is a {@code SessionIdentity} for a CRM user's access token and a
 * {@code CallingService} for a machine access token. Keeping it a domain type is what lets a
 * controller take {@code @AuthenticationPrincipal} without importing this package or parsing
 * claims itself.
 *
 * <p>Built only by {@link CognitoAuthenticationConverter}, after the token has passed
 * {@link CognitoAccessTokenValidator}.
 */
public final class CrmCallerAuthentication extends AbstractAuthenticationToken {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient Object principal;
    private final String name;
    private final Jwt token;

    CrmCallerAuthentication(Object principal, String name, Jwt token,
            Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.principal = principal;
        this.name = name;
        this.token = token;
        setAuthenticated(true);
    }

    @Override
    public Object getPrincipal() {
        return principal;
    }

    /** The validated token, as {@code JwtAuthenticationToken} exposes it. */
    @Override
    public Object getCredentials() {
        return token;
    }

    @Override
    public String getName() {
        return name;
    }
}
