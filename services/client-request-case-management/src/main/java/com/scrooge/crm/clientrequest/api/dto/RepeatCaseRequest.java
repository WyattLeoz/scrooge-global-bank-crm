package com.scrooge.crm.clientrequest.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param caseNumber the earlier case: the one to merge into, or the one this case is not a repeat of */
public record RepeatCaseRequest(@NotBlank @Size(max = 40) String caseNumber) {
}
