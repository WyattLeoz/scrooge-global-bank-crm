package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.domain.client.ClientReassignment;
import com.scrooge.crm.clientmanagement.domain.client.ClientReassignmentPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/client-reassignments")
public class ClientReassignmentController {
    private final ClientReassignmentPort transfers;

    public ClientReassignmentController(ClientReassignmentPort transfers) {
        this.transfers = transfers;
    }

    @PostMapping
    @io.swagger.v3.oas.annotations.Operation(operationId = "reassignClients", summary = "Administrator reassignment of selected clients or an Agent's entire client list",
        security = @io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth", scopes = "client-management/clients.write"))
    public Result transfer(@AuthenticationPrincipal Actor actor, @RequestBody ClientReassignment command,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key, HttpServletRequest request) {
        if (key.isBlank() || key.length() > 128) throw new IllegalArgumentException("Invalid Idempotency-Key");
        return new Result(transfers.transfer(actor, command, key, CorrelationIdFilter.correlationId(request)));
    }

    @io.swagger.v3.oas.annotations.media.Schema(name = "ClientReassignmentResult")
    public record Result(int transferredCount) {}

    @GetMapping("/owners")
    @io.swagger.v3.oas.annotations.Operation(operationId = "listClientOwners", summary = "Administrator list of owner IDs with remaining clients, including disabled and deleted owners",
        security = @io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth", scopes = "client-management/clients.read"))
    public java.util.List<String> owners(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
        return transfers.owners(actor, CorrelationIdFilter.correlationId(request));
    }
}
