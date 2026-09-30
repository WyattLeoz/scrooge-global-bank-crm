package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.external.ConnectorAvailabilityPort;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Allow and deny coverage for {@link ConnectorStatusController}. */
@WebMvcTest(ConnectorStatusController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = ConnectorAvailabilityPort.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class ConnectorStatusControllerTest {

    private final MockMvcTester mvc;
    private final ConnectorAvailabilityPort availability;

    ConnectorStatusControllerTest(MockMvcTester mvc, ConnectorAvailabilityPort availability) {
        this.mvc = mvc;
        this.availability = availability;
    }

    @Test
    void getReportsEachConnectorsRealEnabledState() {
        when(availability.gmailEnabled()).thenReturn(false);
        when(availability.calendarEnabled()).thenReturn(true);

        assertThat(mvc.get().uri("/api/v1/connectors").with(user("11111111-1111-4111-8111-111111111111")))
                .hasStatusOk()
                .bodyJson().extractingPath("$.gmailEnabled").isEqualTo(false);
        assertThat(mvc.get().uri("/api/v1/connectors").with(user("11111111-1111-4111-8111-111111111111")))
                .bodyJson().extractingPath("$.calendarEnabled").isEqualTo(true);
    }

    @Test
    void getWithoutAuthenticationIsRejected() {
        assertThat(mvc.get().uri("/api/v1/connectors")).hasStatus(401);
    }
}
