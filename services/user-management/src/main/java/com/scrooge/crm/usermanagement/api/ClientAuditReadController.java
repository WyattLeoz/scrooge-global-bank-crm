package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.AuditEventPage;
import com.scrooge.crm.usermanagement.domain.audit.ClientAuditReadService;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Filtered machine API backing Client Management's existing public activity endpoint. */
@RestController
@RequestMapping("/internal/v1/clients/{clientId}/audit-events")
public class ClientAuditReadController {

    private final ClientAuditReadService audit;

    public ClientAuditReadController(ClientAuditReadService audit) {
        this.audit = audit;
    }

    @GetMapping
    public AuditEventPage list(
            @AuthenticationPrincipal CallingService caller,
            @PathVariable UUID clientId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return AuditEventPage.from(audit.list(caller, clientId, page, size));
    }
}
