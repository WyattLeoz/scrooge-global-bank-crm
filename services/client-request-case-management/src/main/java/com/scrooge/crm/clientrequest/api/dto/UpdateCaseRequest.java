package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import jakarta.validation.constraints.Size;

/** Every field is optional; an omitted field is left unchanged, and a present one may not be blank. */
public record UpdateCaseRequest(
    RequestCategory category,
    @Size(max = 200) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String clientName,
    @Size(max = 100) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String clientRef,
    @Size(max = 5000) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String details,
    /** A new deadline, such as one agreed with the client. */
    Instant dueAt
) {
}