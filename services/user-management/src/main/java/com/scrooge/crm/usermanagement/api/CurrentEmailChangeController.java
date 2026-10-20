package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.CurrentEmailChangeResponse;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.emailchange.CurrentEmailChangeService;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Normal session authorization applies; callers never supply a target user ID. */
@RestController
@RequestMapping(path = "/api/v1/me/email-change-request", produces = MediaType.APPLICATION_JSON_VALUE)
public class CurrentEmailChangeController {
    private final CurrentEmailChangeService requests;

    public CurrentEmailChangeController(CurrentEmailChangeService requests) {
        this.requests = requests;
    }

    @GetMapping
    public CurrentEmailChangeResponse current(@AuthenticationPrincipal Actor actor) {
        return CurrentEmailChangeResponse.from(requests.current(actor));
    }
}
