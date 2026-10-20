package com.scrooge.crm.clientmanagement.domain.client;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure client-eligibility policy extracted from {@link ClientService#checkEligibility(UUID, String, String)}
 * so the same rules serve the internal eligibility endpoint and the local account-coordination
 * adapter. Cross-entity and cross-owner requests return no lifecycle or verification detail, matching
 * the frozen internal contract reason vocabulary.
 */
public final class ClientEligibilityEvaluator {

    private ClientEligibilityEvaluator() {
    }

    public static ClientEligibilityDecision evaluate(
        Optional<Client> clientResult,
        UUID clientId,
        String requestingActorId,
        String legalEntityId,
        Instant checkedAt
    ) {
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
        if (requestingActorId == null || requestingActorId.isBlank()) {
            throw new IllegalArgumentException("requestingActorId is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legalEntityId is required");
        }

        if (clientResult.isEmpty()) {
            return ClientEligibilityDecision.ineligible(clientId, legalEntityId, null, null, "CLIENT_NOT_FOUND", checkedAt);
        }

        Client client = clientResult.get();

        if (!legalEntityId.equals(client.legalEntityId())) {
            return ClientEligibilityDecision.ineligible(clientId, legalEntityId, null, null, "ENTITY_MISMATCH", checkedAt);
        }
        if (!requestingActorId.equals(client.owningAgentId())) {
            return ClientEligibilityDecision.ineligible(clientId, legalEntityId, null, null, "OWNERSHIP_MISMATCH", checkedAt);
        }

        String lifecycle = client.lifecycle().name();
        String verificationStatus = client.verificationStatus().name();

        if (client.lifecycle() == ClientLifecycle.DELETED) {
            return ClientEligibilityDecision.ineligible(clientId, legalEntityId, lifecycle, verificationStatus, "CLIENT_DELETED", checkedAt);
        }
        if (client.lifecycle() == ClientLifecycle.INACTIVE) {
            return ClientEligibilityDecision.ineligible(clientId, legalEntityId, lifecycle, verificationStatus, "CLIENT_INACTIVE", checkedAt);
        }
        if (client.verificationStatus() != VerificationStatus.APPROVED) {
            return ClientEligibilityDecision.ineligible(clientId, legalEntityId, lifecycle, verificationStatus, "CLIENT_UNVERIFIED", checkedAt);
        }
        return ClientEligibilityDecision.eligible(clientId, legalEntityId, lifecycle, verificationStatus, checkedAt);
    }
}
