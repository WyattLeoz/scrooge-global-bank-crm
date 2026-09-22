package com.scrooge.crm.usermanagement.infrastructure.client;

import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionPort;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionState;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionUnavailableException;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;

/** Fails closed until deployment supplies the authenticated Client Service HTTP adapter. */
@Component
@Profile("!local-test")
public class UnavailableClientTransitionAdapter implements ClientTransitionPort {

    @Override
    public ClientTransitionState blockAssignments(UUID transitionId, UUID agentUserId) {
        throw unavailable();
    }

    @Override
    public ClientTransitionState findTransition(UUID transitionId) {
        throw unavailable();
    }

    @Override
    public void cancelTransition(UUID transitionId, UUID agentUserId) {
        throw unavailable();
    }

    private static ClientTransitionUnavailableException unavailable() {
        return new ClientTransitionUnavailableException("CLIENT_TRANSITION_UNAVAILABLE");
    }
}
