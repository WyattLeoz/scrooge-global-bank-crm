package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Root's choice of the Agent who takes over the promoted Agent's remaining clients. */
public record ClientTransferRequest(@NotNull UUID targetAgentId) {}
