package com.scrooge.crm.usermanagement.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.usermanagement.domain.audit.ClientAuditReadService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ClientAuditUnavailableResponseTest {
    @Test
    void aClientActivityStoreFailureReturnsServiceUnavailableInsteadOfConflict() throws Exception {
        var clientId = UUID.randomUUID();
        var read = mock(ClientAuditReadService.class);
        when(read.list(null, clientId, 0, 20)).thenThrow(
                new ProblemException(Problem.AUDIT_READ_UNAVAILABLE, new IllegalStateException("private-provider-detail")));
        var mvc = MockMvcBuilders.standaloneSetup(new ClientAuditReadController(read))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/internal/v1/clients/{clientId}/audit-events", clientId))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUDIT_STORE_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("Audit history is temporarily unavailable. Please try again."));
    }
}
