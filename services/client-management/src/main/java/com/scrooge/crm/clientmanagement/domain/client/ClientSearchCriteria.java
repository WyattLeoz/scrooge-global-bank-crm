package com.scrooge.crm.clientmanagement.domain.client;

public record ClientSearchCriteria(
    String search,
    ClientLifecycle lifecycle,
    VerificationStatus verificationStatus,
    java.util.UUID owningAgentId
) {

    public ClientSearchCriteria(String search, ClientLifecycle lifecycle, VerificationStatus verificationStatus) {
        this(search, lifecycle, verificationStatus, null);
    }

    public ClientSearchCriteria {
        if (search != null) {
            search = search.strip();
            if (search.length() > 100) {
                throw new IllegalArgumentException("Search query must not exceed 100 characters");
            }
            if (search.isEmpty()) {
                search = null;
            }
        }
        if (lifecycle == ClientLifecycle.DELETED) {
            throw new IllegalArgumentException("Querying soft-deleted clients is not permitted");
        }
    }

    public static ClientSearchCriteria empty() {
        return new ClientSearchCriteria(null, null, null);
    }
}
