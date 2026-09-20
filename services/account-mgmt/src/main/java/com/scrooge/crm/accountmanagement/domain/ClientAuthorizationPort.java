package com.scrooge.crm.accountmanagement.domain;
import java.util.UUID;
public interface ClientAuthorizationPort {
	void authorize(UUID clientId, Actor actor, ClientAction action, String correlationId);
	enum ClientAction {
		CREATE_ACCOUNT, READ_ACCOUNTS, DELETE_ACCOUNT
	}
	record Actor(String subject, String accessToken, String legalEntityId) {
	}
}
