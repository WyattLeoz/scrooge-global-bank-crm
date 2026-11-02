package com.scrooge.crm.usermanagement.domain.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class SessionTerminationReasonTest {

    @Test
    void logoutAndAClosedPageEndOneSessionAndEveryOtherReasonEndsThemAll() {
        assertThat(SessionTerminationReason.LOGOUT.isAccountWide()).isFalse();
        assertThat(SessionTerminationReason.PAGE_CLOSED.isAccountWide()).isFalse();
        assertThat(Arrays.stream(SessionTerminationReason.values())
                .filter(reason -> reason != SessionTerminationReason.LOGOUT
                        && reason != SessionTerminationReason.PAGE_CLOSED))
                .allMatch(SessionTerminationReason::isAccountWide);
    }

    @Test
    void theNewReasonFitsTheColumn() {
        // termination_reason is VARCHAR(40).
        assertThat(Arrays.stream(SessionTerminationReason.values()).map(Enum::name))
                .allMatch(name -> name.length() <= 40);
    }
}
