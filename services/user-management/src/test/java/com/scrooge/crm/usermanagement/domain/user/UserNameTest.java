package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import org.junit.jupiter.api.Test;

class UserNameTest {

    @Test
    void aNameUpToFiftyCharactersIsAccepted() {
        assertThatNoException().isThrownBy(() -> new UserName("A".repeat(50), "B"));
    }

    @Test
    void aBlankMissingOrOverlongNameIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new UserName(" ", "Lovelace"));
        assertThatIllegalArgumentException().isThrownBy(() -> new UserName("Ada", null));
        assertThatIllegalArgumentException().isThrownBy(() -> new UserName("A".repeat(51), "Lovelace"));
    }
}
