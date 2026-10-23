package com.scrooge.crm.usermanagement.integration;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.clienttransition.ClientTransferResult;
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
        private final Map<UUID, ClientTransferResult> receipts = new ConcurrentHashMap<>();
        private final java.util.Set<UUID> loseResponses = ConcurrentHashMap.newKeySet();
        private final Map<UUID, Runnable> beforeTransfers = new ConcurrentHashMap<>();

        void loseNextTransferResponse(UUID id) { loseResponses.add(id); }
        void beforeTransfer(UUID id, Runnable callback) { beforeTransfers.put(id, callback); }

        @Override
        public ClientTransitionState blockAssignments(UUID transitionId, UUID agentUserId) {
            return transitions.computeIfAbsent(transitionId, ignored -> new ClientTransitionState(true, 1));
        }

        @Override
        public ClientTransferResult transferAssignments(UUID transitionId, UUID agentUserId, UUID targetAgentId, UUID operationId, com.scrooge.crm.usermanagement.domain.CorrelationId correlationId) {
            Runnable callback = beforeTransfers.remove(transitionId);
            if (callback != null) callback.run();
            ClientTransferResult receipt = receipts.computeIfAbsent(transitionId, id -> {
                ClientTransitionState current = transitions.get(id);
                if (current == null) throw new IllegalStateException("promotion transition not found in Client Service");
                ClientTransitionState transferred = new ClientTransitionState(true, 0);
                transitions.put(id, transferred);
                return new ClientTransferResult(transferred, current.remainingAssignmentCount());
            });
            if (loseResponses.remove(transitionId)) {
                throw new ProblemException(Problem.CLIENT_TRANSITION_UNAVAILABLE);
            }
            return receipt;
        }

        @Override
        public ClientTransitionState findTransition(UUID transitionId, UUID agentUserId) {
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
