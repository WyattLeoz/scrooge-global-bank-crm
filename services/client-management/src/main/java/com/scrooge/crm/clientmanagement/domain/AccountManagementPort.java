package com.scrooge.crm.clientmanagement.domain;

import java.util.UUID;

public interface AccountManagementPort {

    AccountSummary getAccountSummary(UUID clientId, String legalEntityId);
}
