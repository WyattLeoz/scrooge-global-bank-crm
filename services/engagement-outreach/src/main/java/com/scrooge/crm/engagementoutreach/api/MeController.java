package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.domain.access.Role;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Who the service thinks the caller is. Lets the frontend and tests exercise the full security chain. */
@RestController
@RequestMapping("/api/v1/outreach")
class MeController {

    @GetMapping("/me")
    MeResponse me(CallingUser caller) {
        return new MeResponse(caller.userId(), caller.role());
    }

    record MeResponse(String userId, Role role) {
    }
}
