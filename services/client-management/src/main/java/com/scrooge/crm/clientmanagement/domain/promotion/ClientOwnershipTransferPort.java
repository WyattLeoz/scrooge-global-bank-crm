package com.scrooge.crm.clientmanagement.domain.promotion;

import java.util.UUID;

/** Moves every non-deleted client of one Agent to another, in a single transaction. */
public interface ClientOwnershipTransferPort {

    TransferOutcome transfer(String legalEntityId, UUID transitionId, UUID sourceAgentId, UUID targetAgentId,
            UUID actorUserId, String correlationId, UUID operationId);

    /** A durable refusal fences delayed requests for this operation ID. */
    enum Refusal { INELIGIBLE_TARGET, CONFLICT }

    /** Saved result; business refusals are returned so their receipt commits before HTTP 409. */
    record TransferOutcome(int transferredCount, int remainingAssignmentCount, Refusal refusal) {
        public TransferOutcome(int count, int remaining) { this(count, remaining, null); }

        public TransferOutcome {
            if (transferredCount < 0) {
                throw new IllegalArgumentException("transferredCount must not be negative");
            }
            if (remainingAssignmentCount < 0) {
                throw new IllegalArgumentException("remainingAssignmentCount must not be negative");
            }
        }
    }
}
