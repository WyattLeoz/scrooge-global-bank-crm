package com.scrooge.crm.accountmanagement.infrastructure.security;

import java.util.Arrays;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

final class AccountTokenValidator implements OAuth2TokenValidator<Jwt> {
	private static final String INTERNAL_SCOPE = "account-management/internal.access";
	private final String humanClientId;
	private final String clientManagementClientId;

	AccountTokenValidator(String humanClientId, String clientManagementClientId) {
		this.humanClientId = humanClientId;
		this.clientManagementClientId = clientManagementClientId;
	}

	@Override
	public OAuth2TokenValidatorResult validate(Jwt jwt) {
		boolean valid = "access".equals(jwt.getClaimAsString("token_use"))
				&& (isHumanToken(jwt) || isClientManagementToken(jwt));
		return valid
				? OAuth2TokenValidatorResult.success()
				: OAuth2TokenValidatorResult
						.failure(new OAuth2Error("invalid_token", "Required access-token claims are invalid", null));
	}

	private boolean isHumanToken(Jwt jwt) {
		return humanClientId.equals(jwt.getClaimAsString("client_id")) && notBlank(jwt.getSubject())
				&& notBlank(jwt.getClaimAsString("custom:legal_entity_id"))
				&& notBlank(jwt.getClaimAsString("origin_jti")) && jwt.getClaimAsInstant("auth_time") != null;
	}

	private boolean isClientManagementToken(Jwt jwt) {
		return clientManagementClientId.equals(jwt.getClaimAsString("client_id"))
				&& hasScope(jwt.getClaimAsString("scope"), INTERNAL_SCOPE);
	}

	private boolean hasScope(String claim, String required) {
		return claim != null && Arrays.asList(claim.split("\\s+")).contains(required);
	}

	private boolean notBlank(String value) {
		return value != null && !value.isBlank();
	}
}
