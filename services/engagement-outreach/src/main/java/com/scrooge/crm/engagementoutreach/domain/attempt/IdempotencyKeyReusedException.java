package com.scrooge.crm.engagementoutreach.domain.attempt;

/** The Idempotency-Key was already used by this agent for a different client: 422. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException() {
        super("Idempotency-Key already used for another client");
    }
}
