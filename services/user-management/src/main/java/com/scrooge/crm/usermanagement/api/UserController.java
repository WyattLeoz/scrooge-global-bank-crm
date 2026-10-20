package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.CreateUserRequest;
import com.scrooge.crm.usermanagement.api.dto.ClientTransferRequest;
import com.scrooge.crm.usermanagement.api.dto.ClientTransferResponse;
import com.scrooge.crm.usermanagement.api.dto.MfaRecoveryRequest;
import com.scrooge.crm.usermanagement.api.dto.CurrentPromotionResponse;
import com.scrooge.crm.usermanagement.api.dto.MfaRecoveryResponse;
import com.scrooge.crm.usermanagement.api.dto.PromotionTransitionResponse;
import com.scrooge.crm.usermanagement.api.dto.UpdateUserNameRequest;
import com.scrooge.crm.usermanagement.api.dto.UserCommandResponse;
import com.scrooge.crm.usermanagement.api.dto.UserPage;
import com.scrooge.crm.usermanagement.api.dto.UserResponse;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.credential.AdminPasswordResetService;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryService;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The user directory, direct user reads, administrative name edits, invitations and account lifecycle
 * changes.
 *
 * <p>Every request reaches here only after the current-state entry check, as its {@link Actor}.
 * Nothing here decides a permission: the domain services do, and their refusals become problems in
 * {@code GlobalExceptionHandler}. The lifecycle routes take no body - the route alone names the change,
 * so no payload can choose a status or role.
 */
@RestController
@RequestMapping(path = "/api/v1/users", produces = MediaType.APPLICATION_JSON_VALUE)
public class UserController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    static final int MAX_PAGE_SIZE = 100;

    private final UserDirectoryService directory;
    private final UserProfileService profiles;
    private final UserInvitationService invitations;
    private final UserLifecycleService lifecycle;
    private final AdminPasswordResetService passwordResets;
    private final MfaRecoveryService mfaRecoveries;
    private final PromotionService promotions;

    public UserController(UserDirectoryService directory, UserProfileService profiles, UserInvitationService invitations,
            UserLifecycleService lifecycle, AdminPasswordResetService passwordResets, MfaRecoveryService mfaRecoveries,
            PromotionService promotions) {
        this.directory = directory;
        this.profiles = profiles;
        this.invitations = invitations;
        this.lifecycle = lifecycle;
        this.passwordResets = passwordResets;
        this.mfaRecoveries = mfaRecoveries;
        this.promotions = promotions;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public UserCommandResponse create(
            @AuthenticationPrincipal Actor actor,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey,
            @Valid @RequestBody CreateUserRequest request) {
        return UserCommandResponse.accepted(
                invitations.create(actor, request.toNewUser(), idempotencyKey, CorrelationId.fresh()));
    }

    @PostMapping("/{userId}/invitation-resends")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public UserCommandResponse resendInvitation(
            @AuthenticationPrincipal Actor actor,
            @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        return UserCommandResponse.accepted(invitations.resend(actor, userId, idempotencyKey, CorrelationId.fresh()));
    }

    @PostMapping("/{userId}/password-resets")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public UserCommandResponse resetPassword(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        return UserCommandResponse.accepted(passwordResets.initiate(actor, userId, idempotencyKey, CorrelationId.fresh()));
    }

    @PostMapping(path = "/{userId}/mfa-recoveries", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MfaRecoveryResponse startMfaRecovery(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey,
            @Valid @RequestBody MfaRecoveryRequest request) {
        return MfaRecoveryResponse.accepted(mfaRecoveries.start(actor, userId, request.identityVerified(),
                idempotencyKey, CorrelationId.fresh()));
    }

    @GetMapping("/{userId}/promotion-transitions/current")
    public CurrentPromotionResponse currentPromotion(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId) {
        var transition = promotions.current(actor, userId);
        return new CurrentPromotionResponse(directory.view(actor, userId).role(),
                transition.map(PromotionTransitionResponse::from).orElse(null));
    }

    @PostMapping("/{userId}/promotion-transitions/{transitionId}/refresh")
    public PromotionTransitionResponse refreshPromotion(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @PathVariable UUID transitionId) {
        return PromotionTransitionResponse.from(promotions.refresh(actor, userId, transitionId));
    }

    @PostMapping("/{userId}/promotion-transitions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PromotionTransitionResponse startPromotion(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        return PromotionTransitionResponse.from(promotions.start(actor, userId, idempotencyKey, CorrelationId.fresh()));
    }

    @PostMapping("/{userId}/promotion-transitions/{transitionId}/complete")
    public PromotionTransitionResponse completePromotion(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @PathVariable UUID transitionId) {
        return PromotionTransitionResponse.from(promotions.complete(actor, userId, transitionId, CorrelationId.fresh()));
    }

    @PostMapping(path = "/{userId}/promotion-transitions/{transitionId}/client-transfers",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    public ClientTransferResponse transferPromotionClients(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @PathVariable UUID transitionId, @Valid @RequestBody ClientTransferRequest request) {
        return ClientTransferResponse.from(
                promotions.transferClients(actor, userId, transitionId, request.targetAgentId(), CorrelationId.fresh()));
    }

    @DeleteMapping("/{userId}/promotion-transitions/{transitionId}")
    public PromotionTransitionResponse cancelPromotion(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @PathVariable UUID transitionId) {
        return PromotionTransitionResponse.from(promotions.cancel(actor, userId, transitionId, CorrelationId.fresh()));
    }

    @PostMapping("/{userId}/disable")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public UserCommandResponse disable(
            @AuthenticationPrincipal Actor actor,
            @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        return UserCommandResponse.accepted(lifecycle.disable(actor, userId, idempotencyKey, CorrelationId.fresh()));
    }

    @PostMapping("/{userId}/enable")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public UserCommandResponse enable(
            @AuthenticationPrincipal Actor actor,
            @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        return UserCommandResponse.accepted(lifecycle.enable(actor, userId, idempotencyKey, CorrelationId.fresh()));
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public UserCommandResponse delete(
            @AuthenticationPrincipal Actor actor,
            @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey) {
        return UserCommandResponse.accepted(lifecycle.delete(actor, userId, idempotencyKey, CorrelationId.fresh()));
    }

    @GetMapping
    public UserPage list(
            @AuthenticationPrincipal Actor actor,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return UserPage.from(directory.list(actor, page, size));
    }

    @GetMapping("/{userId}")
    public UserResponse get(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId) {
        return UserResponse.from(directory.view(actor, userId));
    }

    @PatchMapping(path = "/{userId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public UserResponse updateName(
            @AuthenticationPrincipal Actor actor,
            @PathVariable UUID userId,
            @RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = MAX_IDEMPOTENCY_KEY_LENGTH) String idempotencyKey,
            @Valid @RequestBody UpdateUserNameRequest request) {
        return UserResponse.from(
                profiles.renameUser(actor, userId, request.toUserName(), idempotencyKey, CorrelationId.fresh()));
    }
}
