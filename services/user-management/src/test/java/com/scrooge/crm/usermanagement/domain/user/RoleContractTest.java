package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Requirement-level guardrails for the fixed CRM role model. */
class RoleContractTest {

    @Test
    void exposesExactlyTheThreeCanonicalRoles() {
        assertThat(Role.values()).containsExactly(Role.ROOT_ADMIN, Role.ADMIN, Role.AGENT);
    }

    @Test
    void onlyNonRootRolesAreApiAssignable() {
        assertThat(Role.ROOT_ADMIN.isAssignable()).isFalse();
        assertThat(Role.ADMIN.isAssignable()).isTrue();
        assertThat(Role.AGENT.isAssignable()).isTrue();
    }

    @Test
    void ordinaryInvitationInputCannotCreateARootAdmin() {
        assertThatThrownBy(() -> new NewUser(new UserName("Ada", "Lovelace"), "ada@example.test", Role.ROOT_ADMIN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not assignable");
    }
}
