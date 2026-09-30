package com.scrooge.crm.meetingcopilot.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

/**
 * The dev/demo-only auth provider (see {@link SecurityConfig}'s class
 * Javadoc): accepts any username, never checks the password. Obtained
 * through the public bean-factory method, exercised through the public
 * {@link AuthenticationProvider} interface only - the concrete provider
 * class stays private, which this test does not need to reach around.
 */
class SecurityConfigTest {

    private final AuthenticationProvider provider = new SecurityConfig().authenticationProvider();

    @Test
    void authenticatesAnyUsernameRegardlessOfPassword() {
        Authentication request = UsernamePasswordAuthenticationToken.unauthenticated(
                "11111111-1111-1111-1111-111111111111", "whatever-this-is-never-checked");

        Authentication result = provider.authenticate(request);

        assertThat(result.isAuthenticated()).isTrue();
        assertThat(result.getName()).isEqualTo("11111111-1111-1111-1111-111111111111");
        assertThat(result.getAuthorities()).extracting(Object::toString).containsExactly(SecurityConfig.AGENT_AUTHORITY);
    }

    @Test
    void supportsOnlyUsernamePasswordAuthenticationToken() {
        assertThat(provider.supports(UsernamePasswordAuthenticationToken.class)).isTrue();
    }
}
