package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.CaseStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** @param profileChanges only read when completing a personal-details case: written to the client's profile first */
public record ChangeStatusRequest(@NotNull CaseStatus targetStatus, @Size(max = 2000) String reason, @Valid ProfileChangesRequest profileChanges) {
}