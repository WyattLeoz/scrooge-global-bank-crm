package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

public final class ActorJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Set<String> scopes = scopes(jwt.getClaimAsString("scope"));
        var authorities = scopes.stream()
            .map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope))
            .toList();
        AccessTokenIdentity identity = new AccessTokenIdentity(
            jwt.getSubject(),
            jwt.getClaimAsString("origin_jti"),
            jwt.getClaimAsInstant("auth_time"),
            jwt.getClaimAsString("client_id"),
            scopes
        );
        return UsernamePasswordAuthenticationToken.authenticated(identity, null, authorities);
    }

    private Set<String> scopes(String claim) {
        if (claim == null || claim.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(claim.strip().split("\\s+"))
            .filter(scope -> !scope.isBlank())
            .collect(Collectors.toUnmodifiableSet());
    }
}
