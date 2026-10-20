package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

/**
 * Every User Management operation a CRM user can ask for, as the permission policy sees it.
 *
 * <p>Each names what it acts on, because that decides which inputs a permission needs: nothing
 * but the actor's role, the actor's own account, a requested role, or another existing user.
 * Onboarding completion and the public password-reset routes are absent on purpose; they run
 * under their own trust boundaries rather than an authenticated actor's permissions.
 */
public enum UserOperation {

    LIST_USERS(TargetKind.NONE),
    VIEW_AUDIT_EVENTS(TargetKind.NONE),

    VIEW_OWN_PROFILE(TargetKind.SELF),
    UPDATE_OWN_NAME(TargetKind.SELF),
    CHANGE_OWN_PASSWORD(TargetKind.SELF),
    LOG_OUT(TargetKind.SELF),

    /** The target is the role being requested for the new account. */
    CREATE_USER(TargetKind.ROLE),

    VIEW_USER(TargetKind.USER),
    UPDATE_USER_NAME(TargetKind.USER),
    DISABLE_USER(TargetKind.USER),
    ENABLE_USER(TargetKind.USER),
    DELETE_USER(TargetKind.USER),
    START_PROMOTION(TargetKind.USER),
    COMPLETE_PROMOTION(TargetKind.USER),
    COMPLETE_PROMOTION_REPLAY(TargetKind.USER),
    CANCEL_PROMOTION(TargetKind.USER),
    TRANSFER_PROMOTION_CLIENTS(TargetKind.USER),
    REQUEST_EMAIL_CHANGE(TargetKind.USER),
    INITIATE_PASSWORD_RESET(TargetKind.USER),
    START_MFA_RECOVERY(TargetKind.USER),
    RESEND_INVITATION(TargetKind.USER);

    public enum TargetKind {
        /** Decided by the actor's role alone. */
        NONE,
        /** Acts only on the actor's own account. */
        SELF,
        /** Decided by the actor's role and a requested role. */
        ROLE,
        /** Decided by the actor, and another user's current role and identity. */
        USER
    }

    private final TargetKind targetKind;

    UserOperation(TargetKind targetKind) {
        this.targetKind = targetKind;
    }

    public TargetKind targetKind() {
        return targetKind;
    }
}
