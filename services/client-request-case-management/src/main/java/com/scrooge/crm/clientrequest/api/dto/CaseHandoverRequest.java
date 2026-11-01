package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** The agent the clients were transferred from, by their User Management id. */
public record CaseHandoverRequest(@NotNull UUID fromAgentId) {
}
