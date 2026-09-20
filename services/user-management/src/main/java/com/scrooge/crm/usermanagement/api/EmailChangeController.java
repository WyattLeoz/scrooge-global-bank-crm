package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.EmailChangeRequestResponse;
import com.scrooge.crm.usermanagement.api.dto.RequestEmailChangeRequest;
import com.scrooge.crm.usermanagement.api.dto.VerificationCodeRequest;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestService;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeVerificationService;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The administrator initiation and target-only proof-of-possession steps for a login-email change. */
@RestController
@RequestMapping(path = "/api/v1/users", produces = MediaType.APPLICATION_JSON_VALUE)
public class EmailChangeController {
    private final EmailChangeRequestService requests;
    private final EmailChangeVerificationService verifications;

    public EmailChangeController(EmailChangeRequestService requests, EmailChangeVerificationService verifications) {
        this.requests = requests;
        this.verifications = verifications;
    }

    @PostMapping(path = "/{userId}/email-change-requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public EmailChangeRequestResponse request(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @RequestHeader(UserController.IDEMPOTENCY_KEY) @NotBlank @Size(max = UserController.MAX_IDEMPOTENCY_KEY_LENGTH) String key,
            @Valid @RequestBody RequestEmailChangeRequest request) {
        return EmailChangeRequestResponse.from(requests.request(actor, userId, request.email(), key, CorrelationId.fresh()));
    }

    @PostMapping(path = "/{userId}/email-change-requests/{requestId}/verifications", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public EmailChangeRequestResponse verify(@AuthenticationPrincipal Object principal, @PathVariable UUID userId,
            @PathVariable UUID requestId, @Valid @RequestBody VerificationCodeRequest request) {
        SessionIdentity identity = principal instanceof Actor actor ? actor.session() : (SessionIdentity) principal;
        return EmailChangeRequestResponse.from(verifications.verify(identity, userId, requestId, request.code()));
    }
}
