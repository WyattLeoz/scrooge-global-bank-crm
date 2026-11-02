package com.scrooge.crm.clientrequest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientrequest.domain.handover.CaseHandoverService;
import com.scrooge.crm.clientrequest.domain.handover.ClientOwnersPort;
import com.scrooge.crm.clientrequest.infrastructure.security.LocalSecurityConfig;
import com.scrooge.crm.clientrequest.infrastructure.security.StaffReadGuard;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(CaseHandoverController.class)
@Import({LocalSecurityConfig.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@ActiveProfiles("local")
class CaseHandoverControllerTest {

    static final String URI = "/api/v1/cases/handovers";
    static final UUID FROM = UUID.fromString("8f12a7d3-5c4b-4a2e-9f10-6d7e8a9b049e");

    @MockitoBean
    StaffReadGuard staffReadGuard;

    @MockitoBean
    CaseHandoverService handovers;

    @Autowired
    MockMvcTester mvc;

    @Test
    void returnsTheCasesThatMovedHowManyStayedAndTheCheckInsPassedOn() {
        when(handovers.handOver(FROM, "admin-1"))
            .thenReturn(new CaseHandoverService.Handover(List.of("CASE-2026-1010"), 2, List.of("CASE-2026-0990")));

        var response = mvc.post().uri(URI).header("X-Agent-Id", "admin-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"fromAgentId\":\"" + FROM + "\"}");

        assertThat(response).hasStatus(HttpStatus.OK);
        assertThat(response).bodyJson().extractingPath("$.moved[0]").isEqualTo("CASE-2026-1010");
        assertThat(response).bodyJson().extractingPath("$.stayed").isEqualTo(2);
        assertThat(response).bodyJson().extractingPath("$.checkIns[0]").isEqualTo("CASE-2026-0990");
    }

    @Test
    void needsTheAgentTheClientsCameFrom() {
        assertThat(mvc.post().uri(URI).header("X-Agent-Id", "admin-1").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(URI).header("X-Agent-Id", "admin-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"fromAgentId\":\"not-an-id\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(handovers);
    }

    @Test
    void anAgentIsRefusedAndAnUnreadableClientManagementMovesNothing() {
        when(handovers.handOver(FROM, "agent-1")).thenThrow(new CaseHandoverService.AdminsOnly());
        when(handovers.handOver(FROM, "admin-1")).thenThrow(new ClientOwnersPort.Unavailable("down", null));

        assertThat(mvc.post().uri(URI).header("X-Agent-Id", "agent-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"fromAgentId\":\"" + FROM + "\"}")).hasStatus(HttpStatus.FORBIDDEN)
            .bodyJson().extractingPath("$.detail").isEqualTo("Only an admin can move cases with transferred clients");
        assertThat(mvc.post().uri(URI).header("X-Agent-Id", "admin-1").contentType(MediaType.APPLICATION_JSON)
            .content("{\"fromAgentId\":\"" + FROM + "\"}")).hasStatus(HttpStatus.BAD_GATEWAY);
    }
}
