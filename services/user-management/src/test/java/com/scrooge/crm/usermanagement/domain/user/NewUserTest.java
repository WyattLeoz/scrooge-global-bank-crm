package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class NewUserTest {

    private static final UserName NAME = new UserName("Ada", "Lovelace");

    @Test
    void theEmailIsTrimmedBeforeAnythingUsesIt() {
        assertThat(new NewUser(NAME, "  Ada@Bank.com ", Role.AGENT).email()).isEqualTo("Ada@Bank.com");
    }

    @Test
    void rootIsNeverCreatableThroughTheApi() {
        assertThatThrownBy(() -> new NewUser(NAME, "root@bank.com", Role.ROOT_ADMIN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBlankEmailOrAMissingNameOrRoleIsRefused() {
        assertThatThrownBy(() -> new NewUser(NAME, " ", Role.AGENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NewUser(NAME, null, Role.AGENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NewUser(null, "ada@bank.com", Role.AGENT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new NewUser(NAME, "ada@bank.com", null)).isInstanceOf(NullPointerException.class);
    }
}
