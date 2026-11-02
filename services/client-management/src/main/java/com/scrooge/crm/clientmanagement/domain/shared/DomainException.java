package com.scrooge.crm.clientmanagement.domain.shared;

/**
 * A business-rule failure that the API reports as a fixed problem response. The {@link Kind} is the
 * stable contract: the API layer maps each kind to one HTTP status, problem code and detail. The
 * message is diagnostic only, except for {@link Kind#CONFLICT}, whose message is the problem detail.
 *
 * <p>Failures that are caught and handled specially, or that carry extra response fields, keep their
 * own exception types.
 */
public class DomainException extends RuntimeException {

    public enum Kind {
        /** {@code 409 resource-conflict}; the message is the problem detail. */
        CONFLICT,
        /** {@code 409 resource-conflict}: an Account idempotency key reused with a different request. */
        IDEMPOTENCY_CONFLICT,
        /** {@code 409 stale-version}: the resource was modified by another request. */
        STALE_VERSION,
        /** {@code 404 client-not-found}. */
        CLIENT_NOT_FOUND,
        /**
         * {@code 404 resource-not-found}: an absent, deleted or inaccessible account or transaction
         * (or a client behind an Account operation), indistinguishable from each other.
         */
        RESOURCE_NOT_FOUND
    }

    private final Kind kind;

    private DomainException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public static DomainException conflict(String detail) {
        return new DomainException(Kind.CONFLICT, detail);
    }

    public static DomainException idempotencyConflict() {
        return new DomainException(Kind.IDEMPOTENCY_CONFLICT, "Idempotency key was used for another request");
    }

    public static DomainException staleVersion() {
        return new DomainException(Kind.STALE_VERSION, "The client was modified by another request");
    }

    public static DomainException clientNotFound() {
        return new DomainException(Kind.CLIENT_NOT_FOUND, "Client was not found");
    }

    /** An absent, deleted or inaccessible note on a client the caller can see. */
    public static DomainException noteNotFound() {
        return new DomainException(Kind.RESOURCE_NOT_FOUND, "Note is unavailable");
    }

    /** An absent client audit event, one in another legal entity, or one that changed no client record. */
    public static DomainException auditRecordNotFound() {
        return new DomainException(Kind.RESOURCE_NOT_FOUND, "Audit record is unavailable");
    }

    /** An absent or purged import run, or one in another legal entity. */
    public static DomainException importRunNotFound() {
        return new DomainException(Kind.RESOURCE_NOT_FOUND, "Import run is unavailable");
    }

    public static DomainException accountNotFound() {
        return new DomainException(Kind.RESOURCE_NOT_FOUND, "Account is unavailable");
    }

    /**
     * An absent or inaccessible client reached through an Account operation. Account operations use
     * the Account problem vocabulary, so this is a {@code resource-not-found}, not a
     * {@code client-not-found}.
     */
    public static DomainException accountClientNotFound() {
        return new DomainException(Kind.RESOURCE_NOT_FOUND, "Client is unavailable");
    }

    /**
     * The requested transaction resource is absent, belongs to another client, account or legal
     * entity, or is not accessible to the assigned Agent. Every one of these conditions gets the same
     * non-disclosing {@code 404}.
     */
    public static DomainException transactionInaccessible() {
        return new DomainException(Kind.RESOURCE_NOT_FOUND, "The requested transaction resource is not available");
    }
}
