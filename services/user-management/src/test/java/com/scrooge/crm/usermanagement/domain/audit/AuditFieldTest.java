package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Guards the sanitisation allow-list itself.
 *
 * <p>{@link AuditField} is the only reason an audit payload cannot contain a
 * credential, so the enum growing to include one would silently remove that
 * guarantee everywhere at once. This test makes that a build failure rather than a
 * review miss.
 */
class AuditFieldTest {

    private static final Pattern FORBIDDEN =
            Pattern.compile("PASSWORD|TOKEN|SECRET|CODE|TOTP|MFA|SESSION_ID|JTI|CREDENTIAL");

    @Test
    void noAuditFieldNamesACredentialOrSessionIdentifier() {
        for (AuditField field : AuditField.values()) {
            assertThat(FORBIDDEN.matcher(field.name()).find())
                    .withFailMessage(
                            "AuditField.%s names material that must never reach an audit payload. "
                                    + "Audit records must not carry passwords, tokens, TOTP secrets, "
                                    + "verification or reset codes, or session identifiers.",
                            field.name())
                    .isFalse();
        }
    }

    @Test
    void theAllowListIsNotEmpty() {
        // A vacuous pass above would otherwise look like success.
        assertThat(AuditField.values()).isNotEmpty();
    }
}
