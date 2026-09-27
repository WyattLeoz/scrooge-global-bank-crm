package com.scrooge.crm.accountmanagement.api;

import com.scrooge.crm.accountmanagement.domain.RequestActor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
public class RequestActorFactory {
	public RequestActor from(Jwt jwt, String authorization, boolean userInitiated) {
		String token = authorization.substring("Bearer ".length());
		return new RequestActor(jwt.getSubject(), jwt.getClaimAsString("origin_jti"),
				jwt.getClaimAsInstant("auth_time"), jwt.getClaimAsString("custom:legal_entity_id"), token,
				userInitiated);
	}
}
