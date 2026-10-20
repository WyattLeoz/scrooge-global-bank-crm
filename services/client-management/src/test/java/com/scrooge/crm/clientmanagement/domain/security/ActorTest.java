package com.scrooge.crm.clientmanagement.domain.security;

import com.scrooge.crm.clientmanagement.domain.security.Actor;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ActorTest {

    @Test
    void actorCopiesTrustedScopes() {
        var source = new HashSet<>(Set.of("client-management/clients.read"));

        Actor actor = actor("agent-123", "frontend-client", source);
        source.clear();

        assertThat(actor.scopes()).containsExactly("client-management/clients.read");
    }

    @Test
    void actorRequiresTrustedIdentityAndClient() {
        assertThatIllegalArgumentException().isThrownBy(() -> actor(" ", "frontend-client", Set.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> actor("agent-123", " ", Set.of()));
    }

    private Actor actor(String subject, String clientId, Set<String> scopes) {
        return new Actor(
            subject,
            "refresh-family-123",
            Instant.parse("2026-09-15T00:00:00Z"),
            clientId,
            scopes,
            UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1"),
            "SG-TEST-ENTITY"
        );
    }
}
