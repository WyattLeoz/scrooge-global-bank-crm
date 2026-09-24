package com.scrooge.crm.accountmanagement.domain;

import java.time.Instant;

public record RequestActor(String subject, String originJti, Instant authTime, String legalEntityId, String accessToken,
		boolean userInitiated) {
}
