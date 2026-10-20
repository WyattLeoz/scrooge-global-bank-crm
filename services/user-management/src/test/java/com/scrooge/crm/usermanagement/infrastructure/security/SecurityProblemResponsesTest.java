package com.scrooge.crm.usermanagement.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * A refusal never says why, with one exception: a credential transition names itself so the
 * blocked caller can settle the marker they hold.
 */
class SecurityProblemResponsesTest {

    private final SecurityProblemResponses problems = new SecurityProblemResponses();

    @Test
    void aCredentialTransitionNamesItselfForTheBlockedCaller() throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();

        problems.writeCredentialTransitionPending(response);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString())
                .contains("\"status\":403")
                .contains("\"code\":\"credential-transition-active\"");
    }

    @Test
    void everyOtherRefusalStaysConstantAndNamesNoReason() throws IOException {
        MockHttpServletResponse unauthorized = new MockHttpServletResponse();
        problems.writeUnauthorized(unauthorized);
        assertThat(unauthorized.getContentAsString()).doesNotContain("\"code\"");
        assertThat(unauthorized.getHeader("WWW-Authenticate")).isEqualTo("Bearer");

        MockHttpServletResponse forbidden = new MockHttpServletResponse();
        problems.writeForbidden(forbidden);
        assertThat(forbidden.getStatus()).isEqualTo(403);
        assertThat(forbidden.getContentAsString()).doesNotContain("\"code\"");

        MockHttpServletResponse unavailable = new MockHttpServletResponse();
        problems.writeUnavailable(unavailable);
        assertThat(unavailable.getStatus()).isEqualTo(503);
        assertThat(unavailable.getContentAsString()).doesNotContain("\"code\"");
    }
}
