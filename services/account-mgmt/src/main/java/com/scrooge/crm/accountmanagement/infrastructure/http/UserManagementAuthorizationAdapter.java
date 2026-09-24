package com.scrooge.crm.accountmanagement.infrastructure.http;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.scrooge.crm.accountmanagement.domain.AccountException;
import com.scrooge.crm.accountmanagement.domain.AuthorizedActor;
import com.scrooge.crm.accountmanagement.domain.CurrentUserAuthorizationPort;
import com.scrooge.crm.accountmanagement.domain.RequestActor;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Profile("!local")
public class UserManagementAuthorizationAdapter implements CurrentUserAuthorizationPort {
	private static final String REGISTRATION_ID = "user-management";
	private static final String PRINCIPAL = "account-management-service";
	private final RestClient client;

	public UserManagementAuthorizationAdapter(@Qualifier("userManagementRestClient") RestClient client) {
		this.client = client;
	}

	@Override
	public AuthorizedActor authorize(RequestActor actor, boolean activityEligible) {
		var response = client.post().uri("/internal/v1/authorization-checks")
				.attributes(clientRegistrationId(REGISTRATION_ID)).attributes(principal(PRINCIPAL))
				.body(new Request(actor.subject(), actor.originJti(), actor.authTime(), activityEligible,
						actor.userInitiated()))
				.retrieve().body(Response.class);
		if (response == null)
			throw new IllegalStateException("User authorization response body is required");
		if (!response.granted())
			throw new AccountException("user-unauthorized", "The current session is not authorized");
		return new AuthorizedActor(response.userId(), response.role(), response.accountStatus(), actor);
	}

	private record Request(String subject, String originJti, Instant authTime, boolean activityEligible,
			boolean userInitiated) {
	}

	private record Response(boolean granted, UUID userId, String role, String accountStatus, String denialReason,
			Instant checkedAt) {
	}
}
