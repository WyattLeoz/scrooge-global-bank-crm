package com.scrooge.crm.usermanagement.infrastructure.security;

import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/**
 * Turns a validated Cognito access token into one of two distinct kinds of caller.
 *
 * <p>The kind is decided by {@code client_id} alone, against server-side configuration:
 * <ul>
 *   <li>a configured machine client becomes its {@link CallingService}, with
 *       {@link #SERVICE_CALLER} and its token scopes as authorities;</li>
 *   <li>the public human client becomes a {@link SessionIdentity}, with {@link #HUMAN_CALLER}
 *       as its <b>only</b> authority.</li>
 * </ul>
 *
 * <p>A human token's scopes are deliberately discarded. Cognito's public client must not be
 * able to request the internal scope, but if misconfiguration ever let it, the caller would
 * still lack {@link #SERVICE_CALLER} and could not reach {@code /internal/**}. Neither kind
 * carries a CRM role: role, account status and session validity are always read from Aurora,
 * never from token claims.
 */
public final class CognitoAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    /** Held by an access token from the public app client used by CRM users. */
    public static final String HUMAN_CALLER = "CRM_HUMAN_CALLER";

    /** Held by an access token from one of the configured confidential machine clients. */
    public static final String SERVICE_CALLER = "CRM_SERVICE_CALLER";

    private final ServiceAuthProperties auth;

    public CognitoAuthenticationConverter(ServiceAuthProperties auth) {
        this.auth = Objects.requireNonNull(auth, "auth must not be null");
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt token) {
        String clientId = token.getClaimAsString(CognitoAccessTokenValidator.CLIENT_ID);
        if (clientId == null) {
            throw unrecognised();
        }

        Optional<CallingService> service = auth.callingServiceFor(clientId);
        if (service.isPresent()) {
            List<GrantedAuthority> authorities = new ArrayList<>();
            authorities.add(new SimpleGrantedAuthority(SERVICE_CALLER));
            for (String scope : scopes(token)) {
                authorities.add(new SimpleGrantedAuthority("SCOPE_" + scope));
            }
            return new CrmCallerAuthentication(service.get(), service.get().name(), token, authorities);
        }

        if (auth.isHumanClient(clientId)) {
            SessionIdentity identity;
            try {
                identity = new SessionIdentity(token.getSubject(),
                        token.getClaimAsString(CognitoAccessTokenValidator.ORIGIN_JTI),
                        CognitoAccessTokenValidator.authTime(token));
            } catch (IllegalArgumentException | NullPointerException unusable) {
                // The validator rejects these first; this keeps a bypassed validator a 401, not a 500.
                throw new InvalidBearerTokenException("The token lacks the session claims a CRM user token carries.");
            }
            return new CrmCallerAuthentication(identity, identity.subject(), token,
                    List.of(new SimpleGrantedAuthority(HUMAN_CALLER)));
        }

        throw unrecognised();
    }

    private static List<String> scopes(Jwt token) {
        String scope = token.getClaimAsString(CognitoAccessTokenValidator.SCOPE);
        if (scope == null || scope.isBlank()) {
            return List.of();
        }
        return List.of(scope.trim().split("\\s+"));
    }

    private static InvalidBearerTokenException unrecognised() {
        return new InvalidBearerTokenException("The token was issued to an unrecognised app client.");
    }
}
