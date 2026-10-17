package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.RequirementStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** {@code attachmentId} links the file that satisfies the requirement; it is ignored unless RECEIVED. */
public record UpdateRequirementRequest(@NotNull RequirementStatus status, UUID attachmentId, @Size(max = 1000) String note) {
}
