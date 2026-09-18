package com.scrooge.crm.usermanagement.integration;

import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionPort;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransitionState;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Deterministic Client Service boundary for the PostgreSQL promotion workflow test. */
@TestConfiguration(proxyBeanMethods = false)
class PromotionTransitionTestConfiguration {

    @Bean
    @Primary
    RecordingClientTransitionPort recordingClientTransitionPort() {
        return new RecordingClientTransitionPort();
    }

    static final class RecordingClientTransitionPort implements ClientTransitionPort {
        private final Map<UUID, ClientTransitionState> transitions = new ConcurrentHashMap<>();

        @Override
        public ClientTransitionState blockAssignments(UUID transitionId, UUID agentUserId) {
            return transitions.computeIfAbsent(transitionId, ignored -> new ClientTransitionState(true, 1));
        }

        @Override
        public ClientTransitionState findTransition(UUID transitionId) {
            ClientTransitionState state = transitions.get(transitionId);
            if (state == null) {
                throw new IllegalStateException("promotion transition not found in Client Service");
            }
            return state;
        }

        @Override
        public void cancelTransition(UUID transitionId, UUID agentUserId) {
            transitions.remove(transitionId);
        }

        void report(UUID transitionId, int remainingAssignmentCount) {
            transitions.put(transitionId, new ClientTransitionState(true, remainingAssignmentCount));
        }
    }
}
