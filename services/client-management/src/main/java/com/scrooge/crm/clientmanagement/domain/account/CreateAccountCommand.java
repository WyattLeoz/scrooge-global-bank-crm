package com.scrooge.crm.clientmanagement.domain.account;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Account creation command. Field shape and validation constraints match the frozen Account
 * Management {@code CreateAccountRequest} so the ported behavior is identical.
 */
public record CreateAccountCommand(
    UUID clientId,
    String accountType,
    String accountStatus,
    LocalDate openingDate,
    BigDecimal initialDeposit,
    String currency,
    String branchId
) {
}
