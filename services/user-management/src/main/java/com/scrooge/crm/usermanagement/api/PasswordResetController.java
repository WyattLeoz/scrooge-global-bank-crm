package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.PasswordResetRequest;
import com.scrooge.crm.usermanagement.api.dto.PasswordResetCompletionRequest;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.credential.PasswordResetCompletionService;
import com.scrooge.crm.usermanagement.domain.credential.PasswordResetService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Anonymous reset routes. All account-state decisions stay in the domain service. */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class PasswordResetController {
    private final PasswordResetService resets;
    private final PasswordResetCompletionService completions;

    public PasswordResetController(PasswordResetService resets, PasswordResetCompletionService completions) {
        this.resets = resets;
        this.completions = completions;
    }

    @PostMapping(path = "/password-reset-requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void request(@Valid @RequestBody PasswordResetRequest request) {
        resets.request(request.email(), CorrelationId.fresh());
    }

    @PostMapping(path = "/password-reset-completions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void complete(@Valid @RequestBody PasswordResetCompletionRequest request) {
        completions.complete(request.email(), request.code(), request.newPassword(), CorrelationId.fresh());
    }
}
