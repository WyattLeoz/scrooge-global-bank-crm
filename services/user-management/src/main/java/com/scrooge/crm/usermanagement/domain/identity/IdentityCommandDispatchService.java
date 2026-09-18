package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestRepository;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeStatus;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Applies one batch of identity commands at the provider.
 *
 * <p>Deliberately <b>not transactional</b>: it orchestrates the short transactions in
 * {@link IdentityCommandClaimService} and makes every provider call between them with no
 * transaction open, so a slow provider cannot pin database connections that authorisation checks
 * share.
 *
 * <p>Each command reads the user's <em>current</em> CRM state at dispatch time, which supplies the
 * email for provisioning and decides whether the command still applies. A resend for a user who has
 * since onboarded, or an enable for a user who has since been disabled again or deleted, is
 * superseded without a provider call - so a deleted user is never re-enabled at the provider, even
 * by a retry.
 *
 * <p>Crash windows follow the audit dispatcher's. A crash after claiming leaves the row CLAIMED for
 * stale-claim recovery; a crash after the provider applied the change but before settlement is
 * recovered the same way, and the replayed command converges because every port command is
 * idempotent.
 */
@Service
public class IdentityCommandDispatchService {

    private static final Logger log = LoggerFactory.getLogger(IdentityCommandDispatchService.class);

    private final IdentityCommandClaimService claims;
    private final CrmUserRepository users;
    private final EmailChangeRequestRepository emailChanges;
    private final IdentityProviderPort provider;

    public IdentityCommandDispatchService(IdentityCommandClaimService claims, CrmUserRepository users,
            EmailChangeRequestRepository emailChanges, IdentityProviderPort provider) {
        this.claims = claims;
        this.users = users;
        this.emailChanges = emailChanges;
        this.provider = provider;
    }

    public IdentityDispatchResult dispatchBatch() {
        Map<UUID, IdentityCommandSettlement> recovered = claims.recoverStaleClaims();

        // Fresh per batch, so a settlement can only ever match the claim this call made.
        String claimToken = UUID.randomUUID().toString();
        List<IdentityCommandOutbox> batch = claims.claimBatch(claimToken);

        Map<IdentityCommandSettlement, Integer> settlements = new EnumMap<>(IdentityCommandSettlement.class);
        List<UUID> failedCommandIds = new ArrayList<>();
        for (IdentityCommandOutbox command : batch) {
            IdentityCommandSettlement settlement = dispatch(command, claimToken);
            settlements.merge(settlement, 1, Integer::sum);
            if (settlement == IdentityCommandSettlement.FAILED) {
                failedCommandIds.add(command.id());
            }
        }
        return new IdentityDispatchResult(recovered.size(), batch.size(), settlements, failedCommandIds);
    }

    /**
     * Only the provider call is guarded. A failure to read the user or to settle - the database
     * going away - propagates and aborts the batch, leaving the remaining rows claimed for
     * stale-claim recovery rather than calling the provider with no way to record the answer.
     */
    private IdentityCommandSettlement dispatch(IdentityCommandOutbox command, String claimToken) {
        CrmUser user = users.findById(command.userId())
                .orElseThrow(() -> new IllegalStateException("identity command references no user: " + command.id()));

        if (supersededByCrmState(command.commandType(), user)) {
            return claims.supersede(command.id(), claimToken, IdentityCommandClaimService.SUPERSEDED_BY_CRM_STATE);
        }

        IdentityCommandResult result;
        try {
            result = call(command.commandType(), user);
        } catch (RuntimeException providerDefect) {
            // Class name only: an exception message can quote an email.
            log.warn("Identity command {} ({}) for user {} threw: {}",
                    command.id(), command.commandType(), command.userId(), providerDefect.getClass().getSimpleName());
            return claims.settleAfterError(command.id(), claimToken);
        }
        if (result == null) {
            return claims.settleAfterError(command.id(), claimToken);
        }
        return claims.settle(command.id(), claimToken, result);
    }

    private boolean supersededByCrmState(IdentityCommandType type, CrmUser user) {
        return switch (type) {
            case RESEND_INVITATION -> user.status() != AccountStatus.PENDING;
            case ENABLE_USER -> user.status() != AccountStatus.ACTIVE;
            case ACTIVATE_EMAIL -> user.credentialTransitionType() != CredentialTransitionType.EMAIL_CHANGE
                    || user.credentialTransitionId() == null
                    || emailChanges.findById(user.credentialTransitionId())
                            .filter(request -> request.userId().equals(user.id()) && request.status() == EmailChangeStatus.APPLYING)
                            .isEmpty();
            case RESET_PASSWORD, RESET_MFA -> user.status() != AccountStatus.ACTIVE && user.status() != AccountStatus.DISABLED;
            case CREATE_USER, DISABLE_USER, GLOBAL_SIGN_OUT -> false;
        };
    }

    private IdentityCommandResult call(IdentityCommandType type, CrmUser user) {
        return switch (type) {
            case CREATE_USER -> provider.createUser(user.id(), user.email());
            case RESEND_INVITATION -> provider.resendInvitation(user.id());
            case DISABLE_USER -> provider.disableUser(user.id());
            case ENABLE_USER -> provider.enableUser(user.id());
            case ACTIVATE_EMAIL -> provider.activateEmail(user.id(), emailChanges.findById(user.credentialTransitionId())
                    .filter(request -> request.userId().equals(user.id()) && request.status() == EmailChangeStatus.APPLYING)
                    .orElseThrow(() -> new IllegalStateException("email-change command lost its applying request"))
                    .proposedEmail());
            case GLOBAL_SIGN_OUT -> provider.signOutEverywhere(user.id());
            case RESET_PASSWORD -> provider.adminResetPassword(user.id());
            case RESET_MFA -> provider.deleteSoftwareToken(user.id());
        };
    }
}
