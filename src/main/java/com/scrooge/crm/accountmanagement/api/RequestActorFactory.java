package com.scrooge.crm.accountmanagement.api;

import com.scrooge.crm.accountmanagement.domain.ClientAuthorizationPort.Actor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
public class RequestActorFactory {
    public Actor from(Jwt jwt, String authorization) {
        String token = authorization.substring("Bearer ".length());
        return new Actor(jwt.getSubject(), token, jwt.getClaimAsString("custom:legal_entity_id"));
    }
}
