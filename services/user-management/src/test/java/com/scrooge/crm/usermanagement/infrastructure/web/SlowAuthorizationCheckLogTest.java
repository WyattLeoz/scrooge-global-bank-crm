package com.scrooge.crm.usermanagement.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckTrace;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(OutputCaptureExtension.class)
class SlowAuthorizationCheckLogTest {

    private static MockHttpServletRequest checkRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", SlowAuthorizationCheckLog.PATH);
        request.setRequestURI(SlowAuthorizationCheckLog.PATH);
        return request;
    }

    @Test
    void aCheckAtOrOverTheThresholdIsLoggedWithItsPathAndNoIdentity(CapturedOutput output) throws Exception {
        var filter = new SlowAuthorizationCheckLog.Filter(Duration.ZERO, () -> null);
        MockHttpServletRequest request = checkRequest();
        AuthorizationCheckTrace trace = new AuthorizationCheckTrace();
        request.setAttribute(AuthorizationCheckTrace.REQUEST_ATTRIBUTE, trace);
        request.addHeader("Authorization", "Bearer secret-token");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(output).contains("Slow authorization check: totalMs=")
                .contains("path=EXISTING")
                .contains("poolWaitingAtStart=-1")
                .doesNotContain("secret-token");
    }

    @Test
    void aFastCheckIsNotLogged(CapturedOutput output) throws Exception {
        var filter = new SlowAuthorizationCheckLog.Filter(Duration.ofSeconds(10), () -> null);

        filter.doFilter(checkRequest(), new MockHttpServletResponse(), new MockFilterChain());

        assertThat(output).doesNotContain("Slow authorization check");
    }

    @Test
    void aRequestRefusedBeforeTheControllerSaysSo(CapturedOutput output) throws Exception {
        var filter = new SlowAuthorizationCheckLog.Filter(Duration.ZERO, () -> null);

        filter.doFilter(checkRequest(), new MockHttpServletResponse(), new MockFilterChain());

        assertThat(output).contains("path=NONE");
    }

    @Test
    void aNegativeThresholdIsRejected() {
        assertThatThrownBy(() -> new SlowAuthorizationCheckLog.Filter(Duration.ofMillis(-1), () -> null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
