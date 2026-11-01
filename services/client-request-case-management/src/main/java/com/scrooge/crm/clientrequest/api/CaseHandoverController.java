package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.CaseHandoverRequest;
import com.scrooge.crm.clientrequest.domain.handover.CaseHandoverService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admins only: after clients are transferred to another agent, their open cases go with them. */
@RestController
@RequestMapping("/api/v1/cases/handovers")
public class CaseHandoverController {

    private final CaseHandoverService handovers;

    public CaseHandoverController(CaseHandoverService handovers) {
        this.handovers = handovers;
    }

    @PostMapping
    CaseHandoverService.Handover handOver(@Valid @RequestBody CaseHandoverRequest request, Authentication caller) {
        return handovers.handOver(request.fromAgentId(), caller.getName());
    }
}
