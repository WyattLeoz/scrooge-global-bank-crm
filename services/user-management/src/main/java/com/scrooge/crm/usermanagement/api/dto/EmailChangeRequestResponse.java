package com.scrooge.crm.usermanagement.api.dto;

import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequest;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus;
import java.time.Instant;
import java.util.UUID;

public record EmailChangeRequestResponse(UUID requestId, EmailChangeStatus status, Instant expiresAt) {
    public static EmailChangeRequestResponse from(EmailChangeRequest request) {
        return new EmailChangeRequestResponse(request.id(), request.status(), request.expiresAt());
    }
}
