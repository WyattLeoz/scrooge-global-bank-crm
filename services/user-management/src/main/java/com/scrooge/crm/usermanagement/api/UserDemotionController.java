package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.user.UserDemotionService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UserDemotionController {
    private final UserDemotionService demotions;

    public UserDemotionController(UserDemotionService demotions) { this.demotions = demotions; }

    @PostMapping("/api/v1/users/{userId}/demotions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void demote(@AuthenticationPrincipal Actor actor, @PathVariable UUID userId,
            @RequestHeader("Idempotency-Key") String key) {
        if (key.isBlank() || key.length() > 128) throw new IllegalArgumentException("Invalid Idempotency-Key");
        demotions.demote(actor, userId, key, CorrelationId.fresh());
    }
}
