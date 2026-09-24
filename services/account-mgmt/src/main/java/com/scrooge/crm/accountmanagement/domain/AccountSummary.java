package com.scrooge.crm.accountmanagement.domain;

import java.util.UUID;

public record AccountSummary(UUID clientId, int activeAccountCount) {
}
