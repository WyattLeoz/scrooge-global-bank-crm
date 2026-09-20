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

class AuditChangeSetTest {

    @Test
    void anEmptySetRecordsNothing() {
        assertThat(AuditChangeSet.empty().isEmpty()).isTrue();
        assertThat(AuditChangeSet.empty().size()).isZero();
        assertThat(AuditChangeSet.empty().asJson()).isEqualTo("{}");
    }

    @Test
    void recordingTheSameFieldTwiceIsRejected() {
        AuditChangeSet changes = AuditChangeSet.of(AuditChange.set(AuditField.ROLE, "ADMIN"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> changes.with(AuditChange.set(AuditField.ROLE, "AGENT")))
                .withMessageContaining("ROLE");
    }

    @Test
    void changesAreOrderedByFieldDeclarationRatherThanInsertion() {
        AuditChangeSet changes = AuditChangeSet.of(
                AuditChange.set(AuditField.ROLE, "ADMIN"),
                AuditChange.set(AuditField.FIRST_NAME, "Ada"));

        assertThat(changes.changes())
                .extracting(AuditChange::field)
                .containsExactly(AuditField.FIRST_NAME, AuditField.ROLE);
    }

    @Test
    void jsonIsIdenticalForTwoEqualSetsBuiltInDifferentOrders() {
        // The content digest depends on this, which is what lets the final store tell
        // an identical retry from a conflicting replacement.
        AuditChangeSet one = AuditChangeSet.of(
                AuditChange.set(AuditField.ROLE, "ADMIN"),
                AuditChange.set(AuditField.FIRST_NAME, "Ada"));
        AuditChangeSet other = AuditChangeSet.of(
                AuditChange.set(AuditField.FIRST_NAME, "Ada"),
                AuditChange.set(AuditField.ROLE, "ADMIN"));

        assertThat(one.asJson()).isEqualTo(other.asJson());
        assertThat(one).isEqualTo(other);
    }

    @Test
    void jsonShapeNamesTheFieldAndBothSides() {
        AuditChangeSet changes = AuditChangeSet.of(
                new AuditChange(AuditField.ROLE, "AGENT", "ADMIN"));

        assertThat(changes.asJson())
                .isEqualTo("{\"ROLE\":{\"before\":\"AGENT\",\"after\":\"ADMIN\"}}");
    }

    @Test
    void quotesBackslashesAndControlCharactersAreEscaped() {
        AuditChangeSet changes = AuditChangeSet.of(
                AuditChange.set(AuditField.FIRST_NAME, "a\"b\\c\nd\te"));

        assertThat(changes.asJson())
                .isEqualTo("{\"FIRST_NAME\":{\"before\":\"\",\"after\":\"a\\\"b\\\\c\\nd\\te\"}}");
    }

    @Test
    void aValueCannotBreakOutOfItsJsonString() {
        // A naive concatenation would let this value forge a second field.
        AuditChangeSet changes = AuditChangeSet.of(
                AuditChange.set(AuditField.FIRST_NAME, "\",\"after\":\"injected"));

        String json = changes.asJson();
        assertThat(json).containsOnlyOnce("\"after\":\"");
        assertThat(json).isEqualTo(
                "{\"FIRST_NAME\":{\"before\":\"\",\"after\":\"\\\",\\\"after\\\":\\\"injected\"}}");
    }

    @Test
    void toStringNamesFieldsButNotTheirValues() {
        AuditChangeSet changes = AuditChangeSet.of(
                AuditChange.set(AuditField.EMAIL, "secret@example.invalid"));

        assertThat(changes.toString()).contains("EMAIL").doesNotContain("secret@example.invalid");
    }
}
