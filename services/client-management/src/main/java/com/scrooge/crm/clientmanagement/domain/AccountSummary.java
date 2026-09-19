package com.scrooge.crm.clientmanagement.domain;

import java.util.UUID;

public record AccountSummary(
    UUID clientId,
    int activeAccountCount
) {

    public AccountSummary {
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
        if (activeAccountCount < 0) {
            throw new IllegalArgumentException("activeAccountCount cannot be negative");
        }
    }

    public boolean hasActiveAccounts() {
        return activeAccountCount > 0;
    }
}
