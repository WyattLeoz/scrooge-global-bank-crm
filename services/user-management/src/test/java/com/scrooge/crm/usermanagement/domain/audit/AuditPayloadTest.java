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
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class AuditPayloadTest {

    @Test
    void anEmptyPayloadIsAnEmptyJsonObject() {
        assertThat(AuditPayload.empty().json()).isEqualTo("{}");
        assertThat(AuditPayload.empty().isEmpty()).isTrue();
    }

    @Test
    void anEmptyChangeSetProducesTheEmptyPayload() {
        assertThat(AuditPayload.of(AuditChangeSet.empty())).isEqualTo(AuditPayload.empty());
    }

    @Test
    void payloadMirrorsItsChangeSet() {
        AuditChangeSet changes = AuditChangeSet.of(new AuditChange(AuditField.ROLE, "AGENT", "ADMIN"));

        assertThat(AuditPayload.of(changes).json()).isEqualTo(changes.asJson());
        assertThat(AuditPayload.of(changes).isEmpty()).isFalse();
    }

    @Test
    void aStoredPayloadMustBeAJsonObject() {
        assertThatIllegalArgumentException().isThrownBy(() -> AuditPayload.stored("not json"));
        assertThatIllegalArgumentException().isThrownBy(() -> AuditPayload.stored("[]"));
        assertThat(AuditPayload.stored("  {\"ROLE\":{}}  ").json()).isEqualTo("{\"ROLE\":{}}");
    }

    @Test
    void toStringRevealsLengthButNeverContent() {
        AuditPayload payload = AuditPayload.of(
                AuditChangeSet.of(AuditChange.set(AuditField.EMAIL, "secret@example.invalid")));

        assertThat(payload.toString())
                .startsWith("AuditPayload[length=")
                .doesNotContain("secret@example.invalid")
                .doesNotContain("EMAIL");
    }
}
