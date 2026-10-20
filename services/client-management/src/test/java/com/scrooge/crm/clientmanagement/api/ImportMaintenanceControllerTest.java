package com.scrooge.crm.clientmanagement.api;

import static org.mockito.Mockito.verify;

import com.scrooge.crm.clientmanagement.api.dto.ImportCursorResetRequest;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCursorResetService;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ImportMaintenanceControllerTest {
    @Test
    void derivesActorFromAuthenticatedTokenAndUsesInstalledCorrelationId() {
        ImportCursorResetService resets = org.mockito.Mockito.mock(ImportCursorResetService.class);
        var controller = new ImportMaintenanceController(resets);
        var identity = new AccessTokenIdentity("machine-operator", "origin", Instant.EPOCH,
            "maintenance-client", Set.of("client-management/internal.access"));
        var servletRequest = new MockHttpServletRequest();
        servletRequest.setAttribute(CorrelationIdFilter.ATTRIBUTE, "corr-123");

        controller.resetCursor(identity,
            new ImportCursorResetRequest("CORE-BANK", "cursor-10", "approved rewind"), servletRequest);

        verify(resets).resetCursor(org.mockito.ArgumentMatchers.eq("CORE-BANK"),
            org.mockito.ArgumentMatchers.eq("cursor-10"), org.mockito.ArgumentMatchers.eq("machine-operator"),
            org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("corr-123"),
            org.mockito.ArgumentMatchers.eq("approved rewind"));
    }
}
