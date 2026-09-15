package com.scrooge.crm.clientmanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ActorTest {

    @Test
    void actorCopiesTrustedScopes() {
        var source = new HashSet<>(Set.of("client-management/clients.read"));

        Actor actor = new Actor("agent-123", "frontend-client", source);
        source.clear();

        assertThat(actor.scopes()).containsExactly("client-management/clients.read");
    }

    @Test
    void actorRequiresTrustedIdentityAndClient() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Actor(" ", "frontend-client", Set.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> new Actor("agent-123", " ", Set.of()));
    }
}
