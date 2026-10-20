package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.ImportCursorResetRequest;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCursorResetService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** OAuth-protected operator maintenance; actor identity always comes from the access token. */
@RestController
@RequestMapping("/internal/v1/import-maintenance")
public class ImportMaintenanceController {

    private final ImportCursorResetService resets;

    public ImportMaintenanceController(ImportCursorResetService resets) {
        this.resets = resets;
    }

    @PostMapping("/cursor")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetCursor(@AuthenticationPrincipal AccessTokenIdentity actor,
        @Valid @RequestBody ImportCursorResetRequest request, HttpServletRequest servletRequest) {
        resets.resetCursor(request.sourceSystem(), request.targetCursor(), actor.subject(),
            UUID.randomUUID().toString(), CorrelationIdFilter.correlationId(servletRequest), request.reason());
    }
}
