package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityCommandKeyTest {

    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_USER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void theSameOperationAlwaysProducesTheSameKey() {
        assertThat(IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER))
                .isEqualTo(IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER));
        assertThat(IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, "request-1"))
                .isEqualTo(IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, "request-1"));
    }

    @Test
    void differentTypesUsersRequestsAndKindsProduceDifferentKeys() {
        Set<IdentityCommandKey> keys = Set.of(
                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER),
                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, OTHER_USER),
                IdentityCommandKey.forRequest(IdentityCommandType.CREATE_USER, USER, "request-1"),
                IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, "request-1"),
                IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, "request-2"),
                IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, OTHER_USER, "request-1"));

        assertThat(keys).hasSize(6);
    }

    @Test
    void aKeyNamesItsTypeAndFitsTheColumn() {
        IdentityCommandKey key = IdentityCommandKey.forRequest(IdentityCommandType.RESEND_INVITATION, USER, "r".repeat(500));

        assertThat(key.value()).startsWith("RESEND_INVITATION:").hasSizeLessThanOrEqualTo(IdentityCommandKey.MAX_LENGTH);
    }

    @Test
    void aRequestKeyMustIdentifyTheRequest() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, " "));
        assertThatNullPointerException().isThrownBy(() -> IdentityCommandKey.once(IdentityCommandType.CREATE_USER, null));
        assertThatNullPointerException().isThrownBy(() -> IdentityCommandKey.once(null, USER));
    }
}
