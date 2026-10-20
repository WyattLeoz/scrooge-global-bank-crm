package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequest;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Only the authenticated account's pending request; never code hashes or another user's data. */
public record CurrentEmailChangeResponse(Details request) {
    public record Details(UUID requestId, String proposedEmail, EmailChangeStatus status, Instant expiresAt) {}

    public static CurrentEmailChangeResponse from(Optional<EmailChangeRequest> request) {
        return new CurrentEmailChangeResponse(request.map(value -> new Details(
                value.id(), value.proposedEmail(), value.status(), value.expiresAt())).orElse(null));
    }
}
