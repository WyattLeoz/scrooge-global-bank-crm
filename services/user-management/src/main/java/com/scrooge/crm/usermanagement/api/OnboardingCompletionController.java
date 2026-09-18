package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.UserResponse;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.onboarding.OnboardingService;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Onboarding completion, called by the frontend once Cognito's new-password and TOTP set-up
 * challenges have succeeded.
 *
 * <p>The only user API route the current-state check skips, so the caller normally arrives as their
 * token's {@link SessionIdentity} rather than an {@code Actor}. The route accepts no user ID and no
 * body: the account is always the one bound to the token's subject, and {@link OnboardingService}
 * decides everything else.
 */
@RestController
public class OnboardingCompletionController {

    private final OnboardingService onboarding;

    public OnboardingCompletionController(OnboardingService onboarding) {
        this.onboarding = onboarding;
    }

    @PostMapping(path = "/api/v1/me/onboarding-completions", produces = MediaType.APPLICATION_JSON_VALUE)
    public UserResponse complete(
            @AuthenticationPrincipal Object principal,
            @RequestHeader(UserController.IDEMPOTENCY_KEY)
                    @NotBlank @Size(max = UserController.MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        return UserResponse.from(onboarding.complete(tokenOf(principal), idempotencyKey, CorrelationId.fresh()));
    }

    /**
     * The caller's token identity. The filter's exemption is an exact match on the raw path, but Spring MVC
     * routes decoded paths: an equivalent encoded spelling such as {@code onboarding%2Dcompletions} reaches
     * this handler after the ordinary check has run, and then the principal is that check's {@link Actor}.
     * Either way the token is the same, and the security rules admit no other principal here.
     */
    private static SessionIdentity tokenOf(Object principal) {
        if (principal instanceof Actor actor) {
            return actor.session();
        }
        return (SessionIdentity) principal;
    }
}
