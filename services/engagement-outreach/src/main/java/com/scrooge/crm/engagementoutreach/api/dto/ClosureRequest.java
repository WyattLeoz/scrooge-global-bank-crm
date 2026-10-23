package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import jakarta.validation.constraints.NotNull;

/** {@code POST /clients/{clientId}/closures}: DECEASED or ACCOUNT_CLOSED. */
public record ClosureRequest(@NotNull ClosureReason reason) {
}
