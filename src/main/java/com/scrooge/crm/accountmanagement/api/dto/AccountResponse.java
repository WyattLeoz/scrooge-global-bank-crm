package com.scrooge.crm.accountmanagement.api.dto;

import com.scrooge.crm.accountmanagement.domain.Account;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

public record AccountResponse(UUID accountId, UUID clientId, String accountType, String accountStatus,
        LocalDate openingDate, BigDecimal initialDeposit, String currency, String branchId, Instant createdAt,
        long recordVersion) {
    public static AccountResponse from(Account a) {
        return new AccountResponse(a.accountId(), a.clientId(), a.accountType(), a.accountStatus(), a.openingDate(),
                a.initialDeposit(), a.currency(), a.branchId(), a.createdAt(), a.recordVersion());
    }
}
