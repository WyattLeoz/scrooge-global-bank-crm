package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.UpdateUserNameRequest;
import com.scrooge.crm.usermanagement.api.dto.PasswordChangeRequest;
import com.scrooge.crm.usermanagement.api.dto.UserResponse;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.PageHiddenService;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.credential.PasswordChangeService;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryCompletionService;
import com.scrooge.crm.usermanagement.api.dto.MfaRecoveryStatusResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in user's own profile: read it, and edit their own first and last name.
 *
 * <p>Available to every role, root included. The account acted on is always the entry-check
 * Actor's - no user ID is accepted - so this route cannot reach another user.
 */
@RestController
@RequestMapping(path = "/api/v1/me", produces = MediaType.APPLICATION_JSON_VALUE)
public class CurrentUserController {

    private final UserDirectoryService directory;
    private final UserProfileService profiles;
    private final LogoutService logout;
    private final PasswordChangeService passwords;
    private final MfaRecoveryCompletionService mfaRecoveries;
    private final PageHiddenService pageHidden;

    public CurrentUserController(UserDirectoryService directory, UserProfileService profiles, LogoutService logout,
            PasswordChangeService passwords, MfaRecoveryCompletionService mfaRecoveries,
            PageHiddenService pageHidden) {
        this.directory = directory;
        this.profiles = profiles;
        this.logout = logout;
        this.passwords = passwords;
        this.mfaRecoveries = mfaRecoveries;
        this.pageHidden = pageHidden;
    }

    @GetMapping
    public UserResponse get(@AuthenticationPrincipal Actor actor) {
        return UserResponse.from(directory.viewOwnProfile(actor));
    }

    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public UserResponse updateName(
            @AuthenticationPrincipal Actor actor,
            @RequestHeader(UserController.IDEMPOTENCY_KEY)
                    @NotBlank @Size(max = UserController.MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey,
            @Valid @RequestBody UpdateUserNameRequest request) {
        return UserResponse.from(profiles.renameOwn(actor, request.toUserName(), idempotencyKey, CorrelationId.fresh()));
    }

    @PostMapping(path = "/logout")
    public ResponseEntity<Void> logout(
            @AuthenticationPrincipal SessionIdentity identity,
            @RequestHeader(UserController.IDEMPOTENCY_KEY)
                    @NotBlank @Size(max = UserController.MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        logout.logout(identity, CorrelationId.fresh());
        return ResponseEntity.noContent().build();
    }

    /**
     * The page holding this session went away. Always 204, whether or not a valid session was
     * marked: the browser sends this as the page unloads and cannot act on any answer. Not an
     * activity, and needs no {@code Idempotency-Key}, because repeating it changes nothing a
     * reader could tell apart.
     */
    @PostMapping(path = "/session/page-hidden")
    public ResponseEntity<Void> pageHidden(@AuthenticationPrincipal SessionIdentity identity) {
        pageHidden.markPageHidden(identity);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/password-changes", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> changePassword(
            @AuthenticationPrincipal Actor actor, @Valid @RequestBody PasswordChangeRequest request) {
        // Password change is not exempt from the entry check, so the principal is its Actor.
        passwords.change(actor.session(), request.newPassword(), CorrelationId.fresh());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/credential-transition-completions")
    public ResponseEntity<Void> completeCredentialTransition(@AuthenticationPrincipal SessionIdentity identity) {
        passwords.completePendingTransition(identity, CorrelationId.fresh());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(path = "/mfa-recovery-status")
    public MfaRecoveryStatusResponse mfaRecoveryStatus(@AuthenticationPrincipal SessionIdentity identity) {
        return new MfaRecoveryStatusResponse(mfaRecoveries.isRequired(identity));
    }

    @PostMapping(path = "/mfa-recovery-completions")
    public ResponseEntity<Void> completeMfaRecovery(@AuthenticationPrincipal SessionIdentity identity) {
        mfaRecoveries.complete(identity, CorrelationId.fresh());
        return ResponseEntity.noContent().build();
    }
}
